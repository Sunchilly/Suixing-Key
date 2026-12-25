#define CGLTF_IMPLEMENTATION
#include "third_party/cgltf/cgltf.h"

#define STB_IMAGE_IMPLEMENTATION
// bionic 不导出 __emutls_get_address，stb 的线程局部错误串改成普通静态（贴图只在渲染线程上传）
#define STBI_THREAD_LOCAL static
#define STBI_ONLY_PNG
#define STBI_ONLY_JPEG
#include "third_party/stb/stb_image.h"

#include "third_party/meshoptimizer/meshoptimizer.h"
#include "third_party/libwebp/src/webp/decode.h"

#include "sx_gltf.h"

#include <android/asset_manager.h>
#include <android/log.h>
#include <cmath>
#include <cstring>
#include <map>
#include <memory>
#include <vector>

#define LOG_TAG "sxgltf"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

AAssetManager* g_assets = nullptr;

struct ViewSpan {
    const uint8_t* data = nullptr;
    size_t size = 0;
};

// meshopt 解压结果按 buffer_view 缓存，避免同一顶点缓冲被多次解码
std::map<const cgltf_buffer_view*, std::vector<uint8_t>>& decodeCache() {
    static std::map<const cgltf_buffer_view*, std::vector<uint8_t>> cache;
    return cache;
}

bool readAsset(const std::string& path, std::vector<uint8_t>& out) {
    if (!g_assets) return false;
    AAsset* a = AAssetManager_open(g_assets, path.c_str(), AASSET_MODE_BUFFER);
    if (!a) return false;
    const off64_t len = AAsset_getLength64(a);
    out.resize((size_t) len);
    const int got = AAsset_read(a, out.data(), (size_t) len);
    AAsset_close(a);
    return got == (int) len;
}

const uint8_t* viewBytes(const cgltf_buffer_view* bv, size_t& outSize) {
    if (!bv) { outSize = 0; return nullptr; }
    if (!bv->has_meshopt_compression) {
        outSize = bv->size;
        return (const uint8_t*) bv->data;
    }

    auto it = decodeCache().find(bv);
    if (it != decodeCache().end()) {
        outSize = it->second.size();
        return it->second.data();
    }

    const cgltf_meshopt_compression* mc = &bv->meshopt_compression;
    const size_t stride = mc->stride;
    const size_t count = mc->count;
    const uint8_t* src = (const uint8_t*) mc->buffer->data + mc->offset;
    std::vector<uint8_t> dst(count * stride);
    int rc = -1;
    if (mc->mode == cgltf_meshopt_compression_mode_attributes) {
        rc = meshopt_decodeVertexBuffer(dst.data(), count, stride, src, mc->size);
        if (rc == 0) {
            switch (mc->filter) {
                case cgltf_meshopt_compression_filter_octahedral:
                    meshopt_decodeFilterOct(dst.data(), count, stride);
                    break;
                case cgltf_meshopt_compression_filter_quaternion:
                    meshopt_decodeFilterQuat(dst.data(), count, stride);
                    break;
                case cgltf_meshopt_compression_filter_exponential:
                    meshopt_decodeFilterExp(dst.data(), count, stride);
                    break;
                default:
                    break;
            }
        }
    } else {
        rc = meshopt_decodeIndexBuffer(dst.data(), count, stride, src, mc->size);
    }
    if (rc != 0) {
        LOGE("meshopt 解码失败 rc=%d mode=%d count=%zu stride=%zu", rc, (int) mc->mode, count, stride);
        outSize = 0;
        return nullptr;
    }
    auto& slot = decodeCache()[bv];
    slot = std::move(dst);
    outSize = slot.size();
    return slot.data();
}

size_t componentSize(cgltf_type type) {
    switch (type) {
        case cgltf_type_scalar: return 1;
        case cgltf_type_vec2: return 2;
        case cgltf_type_vec3: return 3;
        case cgltf_type_vec4: return 4;
        case cgltf_type_mat2: return 4;
        case cgltf_type_mat3: return 9;
        case cgltf_type_mat4: return 16;
        default: return 1;
    }
}

// 读一个 accessor 的浮点分量到 out（按 elementCount 展开）
// 支持 KHR_mesh_quantization：位置/UV 常是 normalized short/ushort，不能当 float 直接读
bool readFloats(const cgltf_accessor* acc, std::vector<float>& out, size_t wanted) {
    if (!acc) return false;
    out.assign(acc->count * wanted, 0.f);

    size_t size = 0;
    const uint8_t* base = viewBytes(acc->buffer_view, size);
    if (!base) return false;

    const size_t comps = componentSize(acc->type);
    size_t compBytes = 4;
    switch (acc->component_type) {
        case cgltf_component_type_r_8: compBytes = 1; break;
        case cgltf_component_type_r_8u: compBytes = 1; break;
        case cgltf_component_type_r_16: compBytes = 2; break;
        case cgltf_component_type_r_16u: compBytes = 2; break;
        case cgltf_component_type_r_32u: compBytes = 4; break;
        default: compBytes = 4; break;
    }
    const size_t elem = comps * compBytes;
    const size_t stride = acc->stride ? acc->stride : elem;
    const uint8_t* p = base + acc->offset;

    for (size_t i = 0; i < acc->count; i++) {
        for (size_t k = 0; k < wanted && k < comps; k++) {
            float v = 0.f;
            switch (acc->component_type) {
                case cgltf_component_type_r_8:
                    v = acc->normalized ? std::max((float) ((const int8_t*) p)[k] / 127.f, -1.f)
                                        : (float) ((const int8_t*) p)[k];
                    break;
                case cgltf_component_type_r_8u:
                    v = acc->normalized ? (float) p[k] / 255.f : (float) p[k];
                    break;
                case cgltf_component_type_r_16:
                    v = acc->normalized ? std::max((float) ((const int16_t*) p)[k] / 32767.f, -1.f)
                                        : (float) ((const int16_t*) p)[k];
                    break;
                case cgltf_component_type_r_16u:
                    v = acc->normalized ? (float) ((const uint16_t*) p)[k] / 65535.f
                                        : (float) ((const uint16_t*) p)[k];
                    break;
                case cgltf_component_type_r_32u:
                    v = (float) ((const uint32_t*) p)[k];
                    break;
                default:
                    v = ((const float*) p)[k];
                    break;
            }
            out[i * wanted + k] = v;
        }
        p += stride;
    }
    return true;
}

bool readIndices(const cgltf_accessor* acc, std::vector<uint32_t>& out) {
    if (!acc) return false;
    out.resize(acc->count);
    size_t size = 0;
    const uint8_t* base = viewBytes(acc->buffer_view, size);
    if (!base) return false;
    const size_t elem = acc->buffer_view->has_meshopt_compression
                            ? (size_t) acc->buffer_view->meshopt_compression.stride
                            : (acc->component_type == cgltf_component_type_r_16u ? 2u : 4u);
    const size_t stride = acc->stride ? acc->stride : elem;
    const uint8_t* p = base + acc->offset;
    for (size_t i = 0; i < acc->count; i++) {
        if (acc->component_type == cgltf_component_type_r_8u) {
            out[i] = *p;
        } else if (acc->component_type == cgltf_component_type_r_16u) {
            out[i] = *(const uint16_t*) p;
        } else {
            out[i] = *(const uint32_t*) p;
        }
        p += stride;
    }
    return true;
}

GLuint uploadTexture(const cgltf_image* img) {
    if (!img || !img->buffer_view) return 0;
    size_t size = 0;
    const uint8_t* bytes = viewBytes(img->buffer_view, size);
    if (!bytes || !size) return 0;

    stbi_uc* pixels = nullptr;
    int w = 0, h = 0, comp = 0;
    const bool isWebp = img->mime_type && std::strstr(img->mime_type, "webp") != nullptr;
    if (isWebp) {
        pixels = WebPDecodeRGBA(bytes, size, &w, &h);
    } else {
        pixels = stbi_load_from_memory(bytes, (int) size, &w, &h, &comp, 4);
    }
    if (!pixels) { LOGE("贴图解码失败 (%s)", img->mime_type ? img->mime_type : "stb"); return 0; }
    GLuint tex = 0;
    glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glGenerateMipmap(GL_TEXTURE_2D);
    glBindTexture(GL_TEXTURE_2D, 0);
    stbi_image_free(pixels);
    LOGI("贴图 %dx%d", w, h);
    return tex;
}

}  // namespace

namespace sxgltf {

void setAssetManager(AAssetManager* am) { g_assets = am; }

bool loadFromAsset(const std::string& assetPath, SxModel& model) {
    model.parts.clear();
    model.error.clear();
    decodeCache().clear();

    std::vector<uint8_t> file;
    if (!readAsset(assetPath, file) || file.empty()) {
        model.error = "assets 读取失败: " + assetPath;
        return false;
    }

    cgltf_options opt{};
    cgltf_data* data = nullptr;
    if (cgltf_parse(&opt, file.data(), file.size(), &data) != cgltf_result_success) {
        model.error = "GLB 解析失败";
        return false;
    }
    // 模型自带二进制块，不需要外部 buffer 文件
    if (cgltf_load_buffers(&opt, data, nullptr) != cgltf_result_success) {
        // GLB 内嵌 buffer 已在 parse 阶段绑定，这里失败不致命，继续尝试
        LOGI("cgltf_load_buffers 返回非成功，按内嵌 buffer 继续");
    }

    float minv[3] = {1e9f, 1e9f, 1e9f};
    float maxv[3] = {-1e9f, -1e9f, -1e9f};

    // 按节点遍历：每个 mesh 节点带自己的 scale/translation，必须乘上世界矩阵，
    // 否则量化后的零件会全部叠在原点
    // 节点名 → 车身可动件：门/尾门按祖先 *_P 节点判定，枢轴直接取该节点的世界平移
    // （GLB 里 Door_FL_P / LuggageDoor_P 的 translation 就是铰链位置，模型制作者已按此建模）
    struct PoseInfo {
        int doorId = 0;
        int winId = 0;
        float pivot[3] = {0, 0, 0};
        int mirrorId = 0;
        float mirrorPivot[3] = {0, 0, 0};
    };
    auto poseOf = [&](const cgltf_node& node) {
        PoseInfo info;
        int win = 0;
        if (node.name) {
            if (std::strstr(node.name, "WindowGlass_Window_FL")) win = 1;
            else if (std::strstr(node.name, "WindowGlass_Window_FR")) win = 2;
            else if (std::strstr(node.name, "WindowGlass_Window_BL")) win = 3;
            else if (std::strstr(node.name, "WindowGlass_Window_BR")) win = 4;
        }
        info.winId = win;
        // 后视镜：镜子挂在车门上（祖链里有 Door_FL_P），但折合要绕镜座自己的轴，
        // 所以单独记一个 mirrorPivot，渲染时先折镜再跟车门一起转
        for (const cgltf_node* it = &node; it; it = it->parent) {
            if (!it->name) continue;
            int mid = 0;
            if (std::strstr(it->name, "Mirror_Door_FL")) mid = 1;
            else if (std::strstr(it->name, "Mirror_Door_FR")) mid = 2;
            if (!mid) continue;
            cgltf_float mw[16];
            cgltf_node_transform_world(it, mw);
            info.mirrorId = mid;
            info.mirrorPivot[0] = mw[12];
            info.mirrorPivot[1] = mw[13];
            info.mirrorPivot[2] = mw[14];
            break;
        }
        for (const cgltf_node* up = node.parent; up; up = up->parent) {
            if (!up->name) continue;
            int id = 0;
            if (std::strstr(up->name, "Door_FL_P")) id = 1;
            else if (std::strstr(up->name, "Door_FR_P")) id = 2;
            else if (std::strstr(up->name, "Door_BL_P")) id = 3;
            else if (std::strstr(up->name, "Door_BR_P")) id = 4;
            else if (std::strstr(up->name, "LuggageDoor_P")) id = 5;
            if (!id) continue;
            cgltf_float w[16];
            cgltf_node_transform_world(up, w);
            info.doorId = id;
            info.pivot[0] = w[12];
            info.pivot[1] = w[13];
            info.pivot[2] = w[14];
            break;
        }
        return info;
    };

    for (size_t ni = 0; ni < data->nodes_count; ni++) {
        const cgltf_node& node = data->nodes[ni];
        if (!node.mesh) continue;
        // 车模自带一块透明阴影板，不参与渲染（否则车底出现一块白板）
        if (node.name && std::strstr(node.name, "Shadow") != nullptr) continue;
        const PoseInfo pose = poseOf(node);
        cgltf_float world[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        cgltf_node_transform_world(&node, world);

        const cgltf_mesh& mesh = *node.mesh;
        for (size_t pi = 0; pi < mesh.primitives_count; pi++) {
            const cgltf_primitive& prim = mesh.primitives[pi];
            if (prim.type != cgltf_primitive_type_triangles) continue;
            // BLEND 材质默认不画（车底阴影板、灯罩内层都不该出现），
            // 但侧窗玻璃必须画出来，否则车窗永远是空洞、看不出升降
            if (prim.material && prim.material->alpha_mode == cgltf_alpha_mode_blend) {
                const char* mn = prim.material->name;
                const bool window = mn && std::strstr(mn, "WindowGlass") != nullptr;
                if (!window) continue;
            }

            const cgltf_accessor* aPos = nullptr;
            const cgltf_accessor* aNrm = nullptr;
            const cgltf_accessor* aUv = nullptr;
            for (size_t ai = 0; ai < prim.attributes_count; ai++) {
                const cgltf_attribute& at = prim.attributes[ai];
                if (at.type == cgltf_attribute_type_position) aPos = at.data;
                else if (at.type == cgltf_attribute_type_normal) aNrm = at.data;
                else if (at.type == cgltf_attribute_type_texcoord && at.index == 0) aUv = at.data;
            }
            if (!aPos) continue;

            std::vector<float> pos, nrm, uv;
            if (!readFloats(aPos, pos, 3)) continue;
            const size_t vcount = aPos->count;
            readFloats(aNrm, nrm, 3);
            readFloats(aUv, uv, 2);

            std::vector<uint32_t> idx;
            const bool indexed = prim.indices != nullptr;
            if (indexed) {
                if (!readIndices(prim.indices, idx)) continue;
            } else {
                idx.resize(vcount);
                for (size_t i = 0; i < vcount; i++) idx[i] = (uint32_t) i;
            }

            std::vector<float> interleaved(vcount * 8);
            for (size_t i = 0; i < vcount; i++) {
                float* v = &interleaved[i * 8];
                const float px = pos[i * 3 + 0], py = pos[i * 3 + 1], pz = pos[i * 3 + 2];
                v[0] = world[0] * px + world[4] * py + world[8] * pz + world[12];
                v[1] = world[1] * px + world[5] * py + world[9] * pz + world[13];
                v[2] = world[2] * px + world[6] * py + world[10] * pz + world[14];
                if (!nrm.empty()) {
                    const float nx = nrm[i * 3 + 0], ny = nrm[i * 3 + 1], nz = nrm[i * 3 + 2];
                    float tx = world[0] * nx + world[4] * ny + world[8] * nz;
                    float ty = world[1] * nx + world[5] * ny + world[9] * nz;
                    float tz = world[2] * nx + world[6] * ny + world[10] * nz;
                    const float len = std::sqrt(tx * tx + ty * ty + tz * tz);
                    if (len > 1e-6f) { tx /= len; ty /= len; tz /= len; } else { tx = 0; ty = 1; tz = 0; }
                    v[3] = tx; v[4] = ty; v[5] = tz;
                } else {
                    v[3] = 0; v[4] = 1; v[5] = 0;
                }
                if (!uv.empty() && uv.size() >= (i + 1) * 2) {
                    v[6] = uv[i * 2 + 0];
                    v[7] = uv[i * 2 + 1];
                } else {
                    v[6] = 0; v[7] = 0;
                }
                for (int k = 0; k < 3; k++) {
                    minv[k] = std::min(minv[k], v[k]);
                    maxv[k] = std::max(maxv[k], v[k]);
                }
            }

            SxPart part;
            part.vertexCount = (int) vcount;
            part.indexCount = (int) idx.size();
            part.indexed = indexed;
            part.doorId = pose.doorId;
            part.winId = pose.winId;
            part.pivot[0] = pose.pivot[0];
            part.pivot[1] = pose.pivot[1];
            part.pivot[2] = pose.pivot[2];
            part.mirrorId = pose.mirrorId;
            part.mirrorPivot[0] = pose.mirrorPivot[0];
            part.mirrorPivot[1] = pose.mirrorPivot[1];
            part.mirrorPivot[2] = pose.mirrorPivot[2];
            // 质心：后视镜总成是按空间范围归拢的（GLB 里 Mirror_Door_FL 节点只有镜片 18 个顶点，
            // 镜壳/转向灯是兄弟件），所以第二遍按"离镜座多近"把它们并进来
            if (vcount > 0) {
                float sx = 0, sy = 0, sz = 0;
                float pmin[3] = {1e9f, 1e9f, 1e9f}, pmax[3] = {-1e9f, -1e9f, -1e9f};
                for (size_t i = 0; i < vcount; i++) {
                    const float px = interleaved[i * 8 + 0];
                    const float py = interleaved[i * 8 + 1];
                    const float pz = interleaved[i * 8 + 2];
                    sx += px; sy += py; sz += pz;
                    pmin[0] = std::min(pmin[0], px); pmax[0] = std::max(pmax[0], px);
                    pmin[1] = std::min(pmin[1], py); pmax[1] = std::max(pmax[1], py);
                    pmin[2] = std::min(pmin[2], pz); pmax[2] = std::max(pmax[2], pz);
                }
                part.centroid[0] = sx / (float) vcount;
                part.centroid[1] = sy / (float) vcount;
                part.centroid[2] = sz / (float) vcount;
                part.bboxSize[0] = pmax[0] - pmin[0];
                part.bboxSize[1] = pmax[1] - pmin[1];
                part.bboxSize[2] = pmax[2] - pmin[2];
            }

            glGenBuffers(1, &part.vbo);
            glBindBuffer(GL_ARRAY_BUFFER, part.vbo);
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr) (interleaved.size() * sizeof(float)),
                         interleaved.data(), GL_STATIC_DRAW);
            glBindBuffer(GL_ARRAY_BUFFER, 0);

            glGenBuffers(1, &part.ibo);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, part.ibo);
            glBufferData(GL_ELEMENT_ARRAY_BUFFER,
                         (GLsizeiptr) (idx.size() * sizeof(uint32_t)), idx.data(), GL_STATIC_DRAW);
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);

            if (prim.material) {
                const auto& pbr = prim.material->pbr_metallic_roughness;
                part.tint[0] = pbr.base_color_factor[0];
                part.tint[1] = pbr.base_color_factor[1];
                part.tint[2] = pbr.base_color_factor[2];
                if (prim.material->name) part.matName = prim.material->name;
                // C281_Tex_Wheel 的 baseColor 实际上是一张法线图（紫蓝色），当底色贴上去轮胎会变成白圈；
                // 轮胎就该是黑的，这里直接丢掉贴图、给一个深黑底色
                if (part.matName.find("Tex_Wheel") != std::string::npos) {
                    part.tex = 0;
                    part.tint[0] = 0.055f;
                    part.tint[1] = 0.058f;
                    part.tint[2] = 0.062f;
                } else if (part.matName.find("WindowGlass") != std::string::npos) {
                    // 深色隔热玻璃：偏蓝灰、比原来 0.30 灰更暗更实，窗升起/降下能一眼看出来
                    part.tex = 0;
                    part.tint[0] = 0.20f;
                    part.tint[1] = 0.24f;
                    part.tint[2] = 0.30f;
                } else {
                    const cgltf_texture_view& tv = pbr.base_color_texture;
                    if (tv.texture && tv.texture->image) {
                        part.tex = uploadTexture(tv.texture->image);
                    }
                }
            }
            model.parts.push_back(part);
        }
    }

    cgltf_free(data);

    if (model.parts.empty()) {
        model.error = "模型里没有可用三角面";
        return false;
    }

    // ── 后视镜总成归拢 ──
    // GLB 里 Mirror_Door_FL/FR 节点只挂了镜片（18 顶点），镜壳、转向灯是兄弟 primitive。
    // 这里按"质心离镜座多近"把同一侧的件并进后视镜：折合时整只镜子跟着转，而不是只有镜片在动。
    int mirrorAnchors = 0;
    float anchor[2][3] = {{0, 0, 0}, {0, 0, 0}};
    int anchorSet[2] = {0, 0};
    for (const SxPart& p : model.parts) {
        if (!p.mirrorId || p.mirrorId > 2) continue;
        const int a = p.mirrorId - 1;
        if (anchorSet[a]) continue;
        anchor[a][0] = p.mirrorPivot[0];
        anchor[a][1] = p.mirrorPivot[1];
        anchor[a][2] = p.mirrorPivot[2];
        anchorSet[a] = 1;
        mirrorAnchors++;
    }
    if (mirrorAnchors) {
        // 镜壳本体在镜座外侧 0.10~0.22m，三角窗饰条/门把手都在 0.45m 以外；
        // 再用单件包围盒兜一层，长条饰条（窗框、车顶条）整条长度远超 0.5m，直接排除
        const float kRadius = 0.34f;
        const float kMaxDy = 0.20f;
        const float kMaxBox = 0.52f;
        int merged = 0;
        for (SxPart& p : model.parts) {
            for (int a = 0; a < 2; a++) {
                if (!anchorSet[a]) continue;
                const float ax = p.centroid[0] - anchor[a][0];
                const float ay = p.centroid[1] - anchor[a][1];
                const float az = p.centroid[2] - anchor[a][2];
                if (std::fabs(ay) > kMaxDy) continue;
                if (ax * ax + ay * ay + az * az > kRadius * kRadius) continue;
                const float bx = std::max(std::max(p.bboxSize[0], p.bboxSize[1]), p.bboxSize[2]);
                if (bx > kMaxBox) continue;
                // 车漆件不动（后视镜壳是 BlackGlossyPlastic，不参与车漆替换）
                if (p.mirrorId != a + 1) {
                    p.mirrorId = a + 1;
                    p.mirrorPivot[0] = anchor[a][0];
                    p.mirrorPivot[1] = anchor[a][1];
                    p.mirrorPivot[2] = anchor[a][2];
                    merged++;
                }
                break;
            }
        }
        LOGI("后视镜总成：锚点 %d 个，并入 %d 个件", mirrorAnchors, merged);
    }

    for (int k = 0; k < 3; k++) model.center[k] = (minv[k] + maxv[k]) * 0.5f;
    const float dx = maxv[0] - minv[0], dy = maxv[1] - minv[1], dz = maxv[2] - minv[2];
    model.radius = std::sqrt(dx * dx + dy * dy + dz * dz) * 0.5f;
    if (!std::isfinite(model.radius) || model.radius <= 0.f) model.radius = 1.f;
    for (int k = 0; k < 3; k++) if (!std::isfinite(model.center[k])) model.center[k] = 0.f;
    LOGI("模型载入：%zu 个 primitive，半径 %.3f，中心 (%.2f, %.2f, %.2f)", model.parts.size(),
         model.radius, model.center[0], model.center[1], model.center[2]);
    return true;
}

void release(SxModel& model) {
    for (auto& p : model.parts) {
        if (p.vbo) glDeleteBuffers(1, &p.vbo);
        if (p.ibo) glDeleteBuffers(1, &p.ibo);
        if (p.tex) glDeleteTextures(1, &p.tex);
    }
    model.parts.clear();
    decodeCache().clear();
}

}  // namespace sxgltf
