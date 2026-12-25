/**
 * 长安车控 · 本地代理
 * 作用：1) 绕过浏览器 CORS  2) 在服务端完成 RSA-OAEP 加密  3) 会话态保存在本地
 * 仅监听 127.0.0.1，仅供本人车辆自用。
 */
const http = require('http');
const https = require('https');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const BASE = 'https://incallapi.changan.com.cn';
const IOV = 'https://m.iov.changan.com.cn';
// 欧尚云平台网关（OSTSP）
const OSTSP = 'https://ostsp.changan.com.cn';
// 应用凭证不入库：放在 local/keys/appkeys.json（已 gitignore），构建/启动时读取
const KEY_FILE = path.join(__dirname, '..', 'local', 'keys', 'appkeys.json');
let KEYS = { appId: '', appSecret: '', refreshClient: '' };
try { KEYS = Object.assign(KEYS, JSON.parse(fs.readFileSync(KEY_FILE, 'utf8'))); }
catch (e) { console.warn('[keys] 未找到 local/keys/appkeys.json，云端接口不可用：' + e.message); }
const REFRESH_CLIENT = KEYS.refreshClient;
const APP_ID = KEYS.appId;
const APP_SECRET = KEYS.appSecret;
const SIGN_CHARS = 'ABCDEFGHJKMNPQRSTWXYZabcdefhijkmnprstwxyz2345678';
const PORT = 8787;
const STATE_FILE = path.join(__dirname, 'session.json');

const HEADERS = {
  'Accept': 'application/json, text/plain, */*',
  'vcs-app-id': 'inCall',
  'X-Requested-With': 'cn.com.changan.cvim',
  'response-form': 'json',
  'User-Agent': 'okhttp/4.12.0',
};

let session = {};
try { session = JSON.parse(fs.readFileSync(STATE_FILE, 'utf8')); } catch (e) {}
function saveSession() { fs.writeFileSync(STATE_FILE, JSON.stringify(session, null, 2)); }

function request(fullUrl, method, body, extraHeaders) {
  return new Promise((resolve, reject) => {
    const u = new URL(fullUrl);
    const mod = u.protocol === 'https:' ? https : http;
    const opts = {
      hostname: u.hostname, port: u.port || 443, path: u.pathname + u.search,
      method: method || 'GET',
      headers: { ...HEADERS, ...(extraHeaders || {}) },
      timeout: 25000,
    };
    if (body != null) {
      opts.headers['Content-Type'] = opts.headers['Content-Type'] || 'application/x-www-form-urlencoded';
      opts.headers['Content-Length'] = Buffer.byteLength(body);
    }
    const req = mod.request(opts, res => {
      let data = '';
      res.on('data', c => data += c);
      res.on('end', () => {
        try { resolve(JSON.parse(data)); }
        catch (e) { resolve({ raw: data }); }
      });
    });
    req.on('timeout', () => req.destroy(new Error('请求超时')));
    req.on('error', reject);
    if (body != null) req.write(body);
    req.end();
  });
}

const form = obj => Object.entries(obj)
  .filter(([, v]) => v !== undefined && v !== null)
  .map(([k, v]) => encodeURIComponent(k) + '=' + encodeURIComponent(v)).join('&');
const numOrNull = v => (v === undefined || v === null || v === '' ? null : (isNaN(Number(v)) ? null : Number(v)));

// OSTSP 签名算法：sha256(appId&clientId&nonce&timestamp&排序参数&appSecret).toUpperCase()
function flatSign(data) {
  return Object.keys(data).sort().map(k => {
    const v = data[k];
    return k + '=' + (v && typeof v === 'object' ? JSON.stringify(v) : String(v)) + '&';
  }).join('');
}
function signedHeaders(data) {
  const timestamp = String(Date.now());
  let nonce = '';
  for (let i = 0; i < 6; i++) nonce += SIGN_CHARS[Math.floor(Math.random() * SIGN_CHARS.length)];
  const clientId = session.vin || '123456';
  const raw = 'appId=' + APP_ID + '&clientId=' + clientId + '&nonce=' + nonce +
    '&timestamp=' + timestamp + '&' + flatSign(data) + 'appSecret=' + APP_SECRET;
  const sign = crypto.createHash('sha256').update(raw, 'utf8').digest('hex').toUpperCase();
  return { timestamp, nonce, appid: APP_ID, clientId, sign, 'Content-Type': 'application/json' };
}
function signed(path, data) {
  return request(OSTSP + path, 'POST', JSON.stringify(data), signedHeaders(data));
}

// 用 token 占位符替换
function withToken(url) { return url.replace(/TOKEN/g, encodeURIComponent(session.token || '')); }

// token 快过期时自动刷新（refresh 接口实际响应：{status_code:"0", access_token, expires_in, refresh_token}）
async function ensureToken() {
  const rf = session.refresh;
  if (!rf) return;
  if ((session.expiresAt || 0) - Date.now() > 5 * 60 * 1000) return;
  try {
    const url = IOV + '/cac/api/v1/oauth2/refresh_token?client_id=' + REFRESH_CLIENT +
      '&refresh_token=' + encodeURIComponent(rf);
    const r = await request(url, 'GET');
    const d = (r && r.data) || r || {};
    const ok = (r && (r.status_code === '0' || r.status_code === 0 || r.code === 0));
    if (ok && d.access_token) {
      session.token = d.access_token;
      session.refresh = d.refresh_token || rf;
      session.expiresAt = Date.now() + (d.expires_in || 3600) * 1000;
      saveSession();
      console.log('[auth] token 已自动刷新');
    }
  } catch (e) { console.warn('[auth] token 刷新失败', e.message); }
}

// RSA-OAEP(SHA-256, MGF1-SHA256) 加密指令
function encryptCmd(plainObj, publicKeyBase64) {
  const pem = '-----BEGIN PUBLIC KEY-----\n' +
    (publicKeyBase64.match(/.{1,64}/g) || []).join('\n') +
    '\n-----END PUBLIC KEY-----';
  const pub = crypto.createPublicKey(pem);
  const enc = crypto.publicEncrypt({
    key: pub,
    oaepHash: 'sha256',
    padding: crypto.constants.RSA_PKCS1_OAEP_PADDING,
  }, Buffer.from(JSON.stringify(plainObj), 'utf8'));
  return enc.toString('base64');
}

// 从轨迹详情响应中尽力提取 [lng,lat] 点列表（兼容多种字段命名）
function extractTrackPoints(data) {
  if (!data) return [];
  const out = [], seen = new Set();
  const add = (lng, lat) => {
    lng = Number(lng); lat = Number(lat);
    if (!isFinite(lng) || !isFinite(lat)) return;
    if (Math.abs(lng) <= 90 && Math.abs(lat) > 90) { const t = lng; lng = lat; lat = t; }
    if (Math.abs(lng) > 180 || Math.abs(lat) > 90) return;
    if (Math.abs(lng) < 1 && Math.abs(lat) < 1) return;
    const k = lng.toFixed(6) + ',' + lat.toFixed(6); if (seen.has(k)) return; seen.add(k); out.push([lng, lat]);
  };
  const pick = o => {
    const g = (...ks) => { for (const k of ks) { if (o[k] != null && o[k] !== '') return o[k]; } return null; };
    add(g('lng','lon','longitude','gcjLng','gcjLon','bdLng','bdLon','wgsLng','wgsLon','x','aLng'), g('lat','latitude','gcjLat','bdLat','wgsLat','y','aLat'));
  };
  const walk = (o, depth) => {
    if (o == null || depth > 6) return;
    if (typeof o === 'string') {
      const re = /(-?\d{1,3}\.\d{3,})\s*[, ]\s*(-?\d{1,2}\.\d{3,})/g; let m;
      while ((m = re.exec(o))) add(m[1], m[2]);
      return;
    }
    if (Array.isArray(o)) {
      if (o.length >= 2 && typeof o[0] !== 'object' && typeof o[1] !== 'object') { add(o[0], o[1]); return; }
      o.forEach(x => walk(x, depth + 1)); return;
    }
    if (typeof o === 'object') {
      if (o.lng != null || o.lon != null || o.longitude != null || o.gcjLng != null || o.lat != null) { pick(o); return; }
      for (const k of Object.keys(o)) {
        if (/point|track|gps|path|locat|coord|route|line|list|data|pos/i.test(k)) walk(o[k], depth + 1);
      }
    }
  };
  walk(data, 0);
  return out;
}

const routes = {
  // 发送验证码
  async sendCode(p) {
    return request(BASE + '/api/sms/sendAuthcode', 'POST', form({ phone: p.phone }));
  },
  // 登录
  async login(p) {
    const r = await request(BASE + '/app2/api/oauth2login/token/stageOne', 'POST',
      form({ mobile: p.phone, vercode: p.code }));
    if (r && r.code === 0 && r.data) {
      session.token = r.data.access_token;
      session.refresh = r.data.refresh_token;
      session.phone = p.phone || '';
      if (r.data.pinCode) session.pinCode = r.data.pinCode;
      session.expiresAt = Date.now() + (r.data.expires_in || 7200) * 1000;
      saveSession();
      // 拉车辆列表拿 carId
      try {
        const cars = await this.cars({});
        session.cars = cars;
        saveSession();
      } catch (e) {}
      return { ...r, cars: session.cars };
    }
    return r;
  },
  async logout() { session = {}; saveSession(); return { ok: true }; },
  // 车辆列表（原 App 用 GET；POST 会返回 40005「请求方法不支持」）
  async cars() {
    const r = await request(withToken(BASE + '/app2/api/user/cars?type=0&token=TOKEN'), 'GET');
    const arr = (r && Array.isArray(r.data)) ? r.data : [];
    if (arr[0]) {
      session.carId = session.carId || arr[0].carId || arr[0].id;
      session.vin = session.vin || arr[0].vin || '';
      session.carName = arr[0].carName || '';
      // 解析能力清单，供前端精确显示 UNI-V 支持的功能
      let fc = arr[0].funCode;
      if (typeof fc === 'string') { try { fc = JSON.parse(fc); } catch (e) { fc = {}; } }
      session.funCode = fc || {};
      saveSession();
    }
    return r;
  },
  // 车况（getCarData 用 POST；data 本身就是车况对象，167 个字段）
  async status(p) {
    if (p.carId) { session.carId = p.carId; saveSession(); }
    if (!session.carId) throw new Error('未获取到车辆 carId，请重新登录');
    const q = '/appserver/api/index/getCarData?carId=' + encodeURIComponent(session.carId) +
      '&loading=false&ErrorAutoProjectile=false&token=TOKEN';
    const r = await request(withToken(BASE + q), 'POST');
    let node = r && r.data;
    if (typeof node === 'string') { try { node = JSON.parse(node); } catch (e) {} }
    return { code: r && r.code, msg: r && r.msg, carStatus: node || {} };
  },
  // 智能维保：车厂微应用 micro.cn.com.uni.maintainNew 同名路由，接口字段见 web/API.md
  //  GET /mt/uc/api/maintenance/next    → 距下次保养里程/天数、总里程、各零部件健康建议
  //  GET /mt/uc/api/maintenance/history → 维保记录（同 historyId 多项合并，type=20 为下次计划）
  async maintInfo(p) {
    if (!session.token) throw new Error('请先登录');
    if (!session.carId) throw new Error('未获取到车辆 carId，请重新登录');
    const carId = p.carId || session.carId;
    const tok = encodeURIComponent(session.token);
    const h = { 'X-VCS-User-Token': session.token, 'vcs-app-id': 'inCall', 'Language': 'zh_CN',
      'Accept': 'application/json, text/plain, */*', 'Request-Id': crypto.randomUUID() };
    const qNext = '/mt/uc/api/maintenance/next?carId=' + encodeURIComponent(carId) +
      '&appVersion=3.2.0&token=' + tok;
    const qHist = '/mt/uc/api/maintenance/history?currentPage=1&pageSize=50&carId=' +
      encodeURIComponent(carId) + '&token=' + tok;
    const [nxt, hist] = await Promise.all([
      request(IOV + qNext, 'GET', null, h),
      request(IOV + qHist, 'GET', null, h),
    ]);
    const d = (nxt && nxt.data) || {};
    const advices = Array.isArray(d.advices) ? d.advices.map(a => ({
      code: a.maintenanceCode || '', name: a.maintenanceName || '', advise: a.advise || '',
      emergency: a.emergencyLevel || '', mark: a.markedWords || '',
      nextMileage: numOrNull(a.nextMileage), nextTime: numOrNull(a.nextTime),
      remainPct: numOrNull(a.remainPercentage),
    })) : [];
    // 维保记录：同一 historyId 的多项合并；type=20 是系统预测的下次保养计划，不列入历史
    const rawList = (hist && hist.data && Array.isArray(hist.data.list)) ? hist.data.list : [];
    const map = new Map();
    rawList.forEach(x => {
      const type = Number(x.type);
      if (type === 20) return;
      const key = String(x.historyId || x.maintainTime || Math.random());
      if (!map.has(key)) { const m = { time: String(x.maintainTime || '').slice(0, 10), mile: numOrNull(x.maintainMile), dealer: x.dealerName || '', type, items: [] }; map.set(key, m); }
      const m = map.get(key);
      if (x.maintainItem && m.items.indexOf(x.maintainItem) < 0) m.items.push(x.maintainItem);
      if (!m.dealer && x.dealerName) m.dealer = x.dealerName;
    });
    const records = [...map.values()].sort((a, b) => String(b.time).localeCompare(String(a.time)));
    const lastRec = records.find(r => r.type === 0) || records[0] || null;
    return {
      code: nxt && nxt.code, msg: (nxt && nxt.msg) || '',
      totalMile: numOrNull(d.totalMile), mileLeft: numOrNull(d.mileLeft), dayLeft: numOrNull(d.dayLeft),
      maintainMile: numOrNull(d.maintainMile), maintainTime: d.maintainTime || '',
      updateTime: d.updateTime || '', historyId: d.historyId || '',
      lastMile: lastRec ? lastRec.mile : null,
      advices, records,
    };
  },
  // 控车

  async exec(p) {
    const token = session.token, carId = p.carId || session.carId;
    if (!token || !carId) throw new Error('请先登录并选择车辆');

    // 1. pinVerifyCode
    const pv = await request(BASE + '/app2/api/control/createPinVerifyCode', 'POST', form({ token }));
    if (!pv || pv.code !== 0) throw new Error('获取控车码失败：' + ((pv && pv.msg) || '未知'));
    const pinVerifyCode = pv.data;

    // 2. RSA 公钥
    const kr = await request(BASE + '/app2/api/v2/security/key?carId=' + encodeURIComponent(carId) +
      '&moblie=&token=' + encodeURIComponent(token), 'GET');
    if (!kr || kr.code !== 0) throw new Error('获取密钥失败：' + ((kr && kr.msg) || '未知'));
    const pubB64 = typeof kr.data === 'string' ? kr.data : (kr.data.publicKey || kr.data.key);

    // 3. 加密
    const pinInput = p.pin != null ? String(p.pin).trim() : '';
    const plain = {
      pinVerifyCode,
      cmd: p.cmd,
      type: p.cmd,
      pin: pinInput || session.pinCode || '',
      wifiPassword: '',
    };
    console.log('[exec] cmd=', p.cmd, 'pin=', plain.pin ? '已设置('+plain.pin.length+'位)' : '空');
    const s = encryptCmd(plain, pubB64);

    // 4. 执行（空调等指令会附带额外参数，官方 App 以 &key=value 拼在 URL 上）
    const exQ = { carId, token, isNev: '0', s };
    if (p.params && typeof p.params === 'object') {
      for (const k of Object.keys(p.params)) {
        const v = p.params[k];
        if (v != null && v !== '') exQ[k] = String(v);
      }
    }
    const exUrl = BASE + '/app2/api/v3/control/execute?' + form(exQ);
    const ex = await request(exUrl, 'POST');
    if (!ex || ex.code !== 0) throw new Error('指令下发失败：' + ((ex && ex.msg) || '未知'));
    const taskId = ex.data && (ex.data.taskId || ex.data.id);

    // 5. 轮询
    if (!taskId) return { ok: true, msg: '已下发', taskId: null };
    for (let i = 0; i < 40; i++) {
      await new Promise(r => setTimeout(r, 500));
      const chk = await request(BASE + '/api/car/getControlInfo', 'POST',
        form({ token, carId, id: taskId, isNev: '0' }));
      const d = chk && chk.data;
      if (d) {
        const hs = d.handleStatus;
        if (hs === 'Completed') return { ok: true, msg: d.handleStatusDesc || '执行成功', desc: d.handleStatusDesc || '' };
        if (hs === 'Failed' || hs === 'Timeout') throw new Error(d.handleStatusDesc || (hs === 'Timeout' ? '车辆未响应' : '执行失败'));
      }
    }
    return { ok: true, timeout: true, msg: '车辆未在 20 秒内响应（可能处于休眠或信号弱）', taskId };
  },
  // 行驶记录（GET，必须带 startDate；按天汇总里程）
  async driving(p) {
    if (!session.carId) throw new Error('未获取到车辆 carId，请重新登录');
    const sd = p.startDate || '', ed = p.endDate || sd;
    const q = '/app2/api/driving?carId=' + encodeURIComponent(session.carId) +
      '&token=TOKEN&startDate=' + encodeURIComponent(sd) + '&endDate=' + encodeURIComponent(ed);
    const r = await request(withToken(BASE + q), 'GET');
    const arr = (r && Array.isArray(r.data)) ? r.data : [];
    const km = arr.reduce((s, x) => s + (Number(x && x.mileage) || 0), 0);
    return { code: r && r.code, msg: r && r.msg, count: arr.length, km: Math.round(km * 10) / 10, trips: arr };
  },
  // 车辆轨迹：行程列表（/appserver/api/cardata/historyTrack，实测可用）+ 逐点轨迹（historyTrackDetail，部分车型未开放时返回空点）
  async trajectory(p) {
    if (!session.carId) throw new Error('未获取到车辆 carId，请重新登录');
    const tok = session.token, cid = session.carId;
    if (p.id) {
      const d = await request(BASE + '/appserver/api/cardata/historyTrackDetail', 'POST',
        form({ token: tok, carId: cid, isNev: 2, mapType: 'GCJ02', drivingHistoryId: p.id }));
      return { code: d && d.code, msg: (d && d.msg) || '', points: extractTrackPoints(d && d.data) };
    }
    const r = await request(BASE + '/appserver/api/cardata/historyTrack', 'POST', form({ token: tok, carId: cid }));
    const arr = (r && Array.isArray(r.data)) ? r.data : [];
    const list = arr.map(x => ({
      id: x.drivingHistoryId || '', startTime: x.startTime || '', endTime: x.endTime || '',
      spend: numOrNull(x.spendTime), km: numOrNull(x.mileage), avg: numOrNull(x.avrgSpeed),
      oil: numOrNull(x.oil), score: numOrNull(x.score),
      startAddr: x.startAddressName || '', endAddr: x.endAddressName || '',
      startPoi: x.startGpsPoi || '', endPoi: x.endGpsPoi || '', tuid: x.tuid || '',
      speedUp: numOrNull(x.speedUp), speedDown: numOrNull(x.speedDown),
      sharpTurn: numOrNull(x.sharpTurn), overSpeed: numOrNull(x.overSpeed),
      privacy: numOrNull(x.isPrivacyDrvingHistory),
    })).filter(x => x.id).sort((a, b) => String(b.startTime).localeCompare(String(a.startTime)));
    return { code: r && r.code, msg: (r && r.msg) || '', total: list.length, list };
  },
  // 远程拍照相册（车外 360 全景 + 车内拍照）
  async photos(p) {
    if (!session.carId) throw new Error('未获取到车辆 carId，请重新登录');
    const q = '/appserver/api/file/getMediaFilesByUserIdAndCarId?pageIndex=' + encodeURIComponent(p.pageIndex || 0) +
      '&pageSize=' + encodeURIComponent(p.pageSize || 40) + '&carId=' + encodeURIComponent(session.carId) + '&token=TOKEN';
    const r = await request(withToken(BASE + q), 'GET');
    let arr = (r && r.data) || [];
    if (typeof arr === 'string') { try { arr = JSON.parse(arr); } catch (e) { arr = []; } }
    if (!Array.isArray(arr)) arr = (arr && (arr.list || arr.records || arr.rows)) || [];
    return { code: r && r.code, msg: r && r.msg, list: arr };
  },
  // 动态发现车辆支持的指令（用于找出尾翼等专属功能）
  async capabilities() {
    if (!session.token || !session.carId) return { cmds: [] };
    const r = await request(BASE + '/api/car/getControlInfo', 'POST',
      form({ token: session.token, carId: session.carId, isNev: '0' }));
    const cmds = new Set();
    function walk(o) {
      if (!o || typeof o !== 'object') return;
      if (Array.isArray(o)) { o.forEach(walk); return; }
      for (const k of Object.keys(o)) {
        if (/cmd|command|action|code/i.test(k) && typeof o[k] === 'string') cmds.add(o[k]);
        else walk(o[k]);
      }
    }
    walk(r && r.data);
    return { cmds: [...cmds] };
  },
  // 智能维保 / 车辆体检：车厂 App 内置 carcheck 接口（incallapi）
  // 仅请求页面实际使用的 getCheckResult + getCheckList（原先 4 个并发请求已精简为 2 个，降低首屏耗时）
  async carcheck(p) {
    if (!session.token || !session.carId) throw new Error('请先登录并选择车辆');
    const f = form({ carId: p.carId || session.carId, token: session.token });
    const [result, list] = await Promise.all([
      request(BASE + '/appserver/api/carcheck/getCheckResult', 'POST', f),
      request(BASE + '/appserver/api/carcheck/getCheckList', 'POST', f),
    ]);
    return {
      code: result && result.code, msg: result && result.msg,
      result: (result && result.data) || null,
      list: (list && Array.isArray(list.data)) ? list.data : [],
    };
  },
  // 蓝牙钥匙：车厂 App 内置接口的 ostsp 云端钥匙接口（授权项/车主钥匙/分享钥匙）
  async bleKeys(p) {
    if (!session.token) throw new Error('请先登录');
    const userToken = session.token, vin = session.vin || '';
    const P = '/driverCenter/bluetoothKey/v1/api/app/';
    const [auth, owner, share, sharedToMe] = await Promise.all([
      signed(P + 'queryAllAuthList', { userToken }),
      signed(P + 'queryOwnerKey', { userToken, vin }),
      signed(P + 'queryShareKey', { userToken, vin }),
      signed(P + 'queryShareToMeKeyTwo', { userToken, vin }),
    ]);
    const arr = x => (x && Array.isArray(x.data)) ? x.data : [];
    return {
      code: auth && auth.code, vin,
      auth: arr(auth), owner: (owner && owner.data) || null,
      ownerMsg: owner && owner.msg,
      share: arr(share), sharedToMe: arr(sharedToMe),
    };
  },
  // 浏览器版没有系统级拉起能力，APK 原生桥接会覆盖此方法
  async launchOem() { return { ok: false, msg: '请在 APK 内使用' }; },
  // 会话状态
  state() {
    return {
      loggedIn: !!session.token,
      phone: session.phone || '',
      carId: session.carId || '',
      vin: session.vin || '',
      carName: session.carName || '',
      pinSet: !!(session.pinCode && String(session.pinCode).trim()),
      funCode: session.funCode || null,
      expiresAt: session.expiresAt || 0,
      cars: session.cars || null,
    };
  },
  setCar(p) { session.carId = p.carId; if (p.vin) session.vin = p.vin; saveSession(); return { ok: true }; },
  setPin(p) { session.pinCode = p.pin; saveSession(); return { ok: true }; },
};

// 仅允许本机同源访问：Host 白名单防 DNS rebinding；静态资源白名单防源码/会话文件泄露
const LOCAL_HOSTS = new Set(['127.0.0.1:' + PORT, 'localhost:' + PORT]);
const ALLOWED_STATIC = [
  /^\/$/,
  /^\/index\.html$/,
  /^\/js\/three\/[A-Za-z0-9_.-]+\.js$/,
  /^\/3D\/[A-Za-z0-9_.-]+\.glb$/,
  /^\/3D\/thumbs\/[A-Za-z0-9_.-]+\.(?:jpg|jpeg|png|webp)$/,
];
const LOCAL_ORIGIN = /^https?:\/\/(?:127\.0\.0\.1|localhost):8787$/i;

const server = http.createServer(async (req, res) => {
  // 1) Host 校验：只接受 127.0.0.1:8787 / localhost:8787
  const host = String(req.headers.host || '').toLowerCase();
  if (!LOCAL_HOSTS.has(host)) {
    res.writeHead(403, { 'Content-Type': 'text/plain; charset=utf-8' });
    return res.end('forbidden host');
  }
  if (req.method === 'OPTIONS') { res.writeHead(204); return res.end(); }

  // 2) 静态文件：严格白名单（index.html、three.js、3D 模型与缩略图），其余一律 404
  if (req.method === 'GET' && !req.url.startsWith('/api/')) {
    const pathname = req.url.split('?')[0];
    if (pathname === '/favicon.ico') { res.writeHead(204); return res.end(); }
    const allowed = ALLOWED_STATIC.some(re => re.test(pathname));
    const fp = path.join(__dirname, pathname === '/' ? 'index.html' : pathname.replace(/^\/+/, ''));
    if (allowed && fp.startsWith(__dirname + path.sep) && fs.existsSync(fp) && fs.statSync(fp).isFile()) {
      const MIME = { '.html':'text/html; charset=utf-8', '.js':'application/javascript; charset=utf-8',
        '.glb':'model/gltf-binary', '.jpg':'image/jpeg', '.jpeg':'image/jpeg', '.png':'image/png',
        '.webp':'image/webp', '.css':'text/css; charset=utf-8', '.json':'application/json' };
      const ext = path.extname(fp).toLowerCase();
      res.writeHead(200, { 'Content-Type': MIME[ext] || 'application/octet-stream',
        'Cache-Control': 'no-store, no-cache, must-revalidate, max-age=0',
        'X-Content-Type-Options': 'nosniff' });
      return res.end(fs.readFileSync(fp));
    }
    res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
    return res.end('not found');
  }

  // 3) API：仅同源页面可调用（无 Origin 的本机工具请求放行），去掉 CORS 通配
  const origin = req.headers.origin;
  if (origin && !LOCAL_ORIGIN.test(origin)) {
    res.writeHead(403, { 'Content-Type': 'application/json; charset=utf-8' });
    return res.end(JSON.stringify({ error: 'forbidden origin' }));
  }

  // API
  let body = '';
  for await (const c of req) {
    body += c;
    if (body.length > 256 * 1024) {
      res.writeHead(413, { 'Content-Type': 'application/json; charset=utf-8' });
      return res.end(JSON.stringify({ error: '请求体过大' }));
    }
  }
  let params = {};
  try { params = JSON.parse(body || '{}'); } catch (e) {}
  const name = req.url.replace('/api/', '').split('?')[0];
  const fn = routes[name];
  if (!fn) { res.writeHead(404); return res.end(JSON.stringify({ error: 'unknown api' })); }
  if (!APP_ID || !APP_SECRET) {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    return res.end(JSON.stringify({ error: '缺少应用凭证：请在 local/keys/appkeys.json 配置 appId/appSecret/refreshClient 后重启' }));
  }
  try {
    if (!['login', 'sendCode', 'logout', 'setPin'].includes(name)) await ensureToken();
    const out = await fn.call(routes, params);
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(out));
  } catch (e) {
    res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify({ error: e.message }));
  }
});

server.listen(PORT, '127.0.0.1', () => {
  console.log(`长安车控客户端已启动: http://127.0.0.1:${PORT}`);
});
