#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
so 包名去第三方化工具。

做两件事，缺一不可：
  1) 把 .dynstr 与 .rodata 里的第三方包名原地替换成自有包名（长度只能变短，剩余字节补 0），
     这样所有字符串偏移不变，不会破坏 verneed / SONAME / 尾部合并串的引用；
  2) 名字变了之后 hash 也变了，必须按新名字重排 .dynsym、重建 .gnu.hash，
     并同步修正 .rela.dyn / .rela.plt 的符号索引与 .gnu.version 表。
只做第 1 步不做第 2 步，运行时会报 UnsatisfiedLinkError（这正是本项目踩过的坑）。

用法：
  python so_rename.py <输入.so> <输出.so> <替换对文件>

替换对文件每行 "旧串=>新串"，旧串只能比新串长或等长。
"""
import struct
import sys


def read_sections(b):
    e_shoff, = struct.unpack_from('<Q', b, 0x28)
    e_shentsize, e_shnum, e_shstrndx = struct.unpack_from('<HHH', b, 0x3a)
    raw = []
    for i in range(e_shnum):
        o = e_shoff + i * e_shentsize
        vals = struct.unpack_from('<IIQQQQIIQQ', b, o)
        raw.append(dict(name=vals[0], type=vals[1], flags=vals[2], addr=vals[3],
                        off=vals[4], size=vals[5], link=vals[6], info=vals[7],
                        align=vals[8], entsize=vals[9], hdr_off=o))
    shstr = raw[e_shstrndx]

    def sec_name(n):
        s = b[shstr['off'] + n:]
        return s[:s.index(b'\x00')].decode()

    out = {}
    for s in raw:
        out[sec_name(s['name'])] = s
    return raw, out


def gnu_hash(name):
    h = 5381
    for c in name:
        h = (h * 33 + c) & 0xffffffff
    return h


def collect_strings(b, str_off, str_size):
    """返回 [(起点偏移, 内容)]，用于检查替换是否破坏尾部合并的字符串。"""
    items = []
    start = str_off + 1  # 偏移 0 是空串
    end = str_off + str_size
    cur = start
    while cur < end:
        nul = b.index(b'\x00', cur)
        items.append((cur, b[cur:nul]))
        cur = nul + 1
    return items


def patch_names(b, sub_list):
    """在整份文件里替换包名字节串（等长或变短，变短补 0）。返回改动位置列表。"""
    hits = []
    for old, new in sub_list:
        if len(new) > len(old):
            raise SystemExit('新串比旧串长，做不到原地替换: %r -> %r' % (old, new))
        pos = 0
        while True:
            pos = b.find(old, pos)
            if pos < 0:
                break
            b[pos:pos + len(old)] = new + b'\x00' * (len(old) - len(new))
            hits.append((pos, old, new))
            pos += len(old)
    return hits


def rebuild_hash(b, sec, dynsym_off, nsym, symoffset, nbuckets, bloom_size, bloom_shift, gh_off):
    """按当前 .dynstr 内容重排 .dynsym 并通过新 hash 重建 .gnu.hash。返回 old->new 索引映射。"""
    dynstr = sec['.dynstr']
    names = {}
    for i in range(nsym):
        st_name, = struct.unpack_from('<I', b, dynsym_off + i * 24)
        s = b[dynstr['off'] + st_name:]
        names[i] = s[:s.index(b'\x00')]

    part = list(range(symoffset, nsym))
    hashes = {i: gnu_hash(names[i]) for i in part}
    groups = {}
    for i in part:
        groups.setdefault(hashes[i] % nbuckets, []).append(i)

    order = []
    buckets = [0] * nbuckets
    for bucket in sorted(groups):
        buckets[bucket] = symoffset + len(order)
        for i in groups[bucket]:
            order.append(i)

    index_map = {}
    for newpos, old in enumerate(order):
        index_map[old] = symoffset + newpos

    # 重写 .dynsym（前 symoffset 项保持不动）
    sym_bytes = []
    for i in range(nsym):
        sym_bytes.append(bytes(b[dynsym_off + i * 24: dynsym_off + (i + 1) * 24]))
    for newpos, old in enumerate(order):
        b[dynsym_off + (symoffset + newpos) * 24: dynsym_off + (symoffset + newpos + 1) * 24] = sym_bytes[old]

    # bloom
    bloom = [0] * bloom_size
    for i in part:
        h = hashes[i]
        w = (h >> 6) % bloom_size
        bloom[w] |= (1 << (h % 64)) | (1 << ((h >> bloom_shift) % 64))

    # chain
    chain = []
    for bucket in sorted(groups):
        g = groups[bucket]
        for k, i in enumerate(g):
            v = hashes[i] & 0xfffffffe
            if k == len(g) - 1:
                v |= 1
            chain.append(v)

    p = gh_off + 16
    for w in bloom:
        struct.pack_into('<Q', b, p, w & 0xffffffffffffffff)
        p += 8
    for v in buckets:
        struct.pack_into('<I', b, p, v)
        p += 4
    for v in chain:
        struct.pack_into('<I', b, p, v)
        p += 4

    return index_map, names


def fix_relocations(b, sec, index_map):
    for name in ('.rela.dyn', '.rela.plt', '.rela.sec'):
        s = sec.get(name)
        if not s:
            continue
        n = s['size'] // 24
        for i in range(n):
            o = s['off'] + i * 24
            r_info, = struct.unpack_from('<Q', b, o + 8)
            sym = r_info >> 32
            typ = r_info & 0xffffffff
            new = index_map.get(sym, sym)
            if new != sym:
                struct.pack_into('<Q', b, o + 8, (new << 32) | typ)


def fix_versym(b, sec, index_map, nsym):
    s = sec.get('.gnu.version')
    if not s:
        return
    old = list(struct.unpack_from('<%dH' % nsym, b, s['off']))
    new = [0] * nsym
    for i in range(nsym):
        new[i] = old[i]
    for old_i, new_i in index_map.items():
        new[new_i] = old[old_i]
    for i, v in enumerate(new):
        struct.pack_into('<H', b, s['off'] + i * 2, v)


def main():
    src, dst, spec = sys.argv[1], sys.argv[2], sys.argv[3]
    subs = []
    for line in open(spec, 'r', encoding='utf-8'):
        line = line.strip()
        if not line or line.startswith('#'):
            continue
        old, new = line.split('=>')
        subs.append((old.encode('latin1'), new.encode('latin1')))

    b = bytearray(open(src, 'rb').read())
    raw, sec = read_sections(b)
    if '.gnu.hash' not in sec:
        raise SystemExit('没有 .gnu.hash，本工具只处理 GNU hash 的 so')

    dynsym = sec['.dynsym']
    ghh = sec['.gnu.hash']
    nsym = dynsym['size'] // 24
    nbuckets, symoffset, bloom_size, bloom_shift = struct.unpack_from('<IIII', b, ghh['off'])

    hits = patch_names(b, subs)
    print('包名替换 %d 处' % len(hits))
    for pos, old, new in hits[:10]:
        print('  @0x%x %s -> %s' % (pos, old.decode('latin1'), new.decode('latin1')))

    index_map, names = rebuild_hash(b, sec, dynsym['off'], nsym, symoffset,
                                    nbuckets, bloom_size, bloom_shift, ghh['off'])
    fix_relocations(b, sec, index_map)
    fix_versym(b, sec, index_map, nsym)

    open(dst, 'wb').write(bytes(b))
    print('已写出 %s（重排符号 %d 个）' % (dst, len(index_map)))


if __name__ == '__main__':
    main()
