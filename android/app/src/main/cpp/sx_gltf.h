// 随行 · GLB 加载（cgltf + meshoptimizer + stb_image）
// 只保留渲染需要的部分：顶点位置/法线/UV、索引、baseColor 贴图。
#pragma once

#include <GLES2/gl2.h>
#include <android/asset_manager.h>
#include <string>
#include <vector>
struct SxPart {
    GLuint vbo = 0;        // interleaved: pos(3) normal(3) uv(2)
    GLuint ibo = 0;
    int vertexCount = 0;
    int indexCount = 0;
    GLuint tex = 0;
    bool indexed = false;
    float tint[3] = {0.86f, 0.88f, 0.92f};  // 材质 baseColorFactor，用来区分车漆/轮胎/玻璃
    std::string matName;                     // 材质名（C281_CarPaint / WindowGlass / Light_* …），车漆判定靠它
    int doorId = 0;                          // 1=左前 2=右前 3=左后 4=右后 5=尾门（按节点祖先名判定）
    int winId = 0;                           // 1=左前 2=右前 3=左后 4=右后（车窗玻璃，跟着所属门一起动）
    float pivot[3] = {0, 0, 0};              // 所属门/尾门的枢轴（模型空间，直接取 GLB 里 *_P 节点的平移）
    int mirrorId = 0;                        // 1=左后视镜 2=右后视镜（锁车折合，按节点名 Mirror_Door_FL/FR）
    float mirrorPivot[3] = {0, 0, 0};         // 镜座转轴（模型空间，取 Mirror 节点的世界平移）
    float centroid[3] = {0, 0, 0};            // 顶点质心（模型空间），用来把镜壳/转向灯并进后视镜总成
    float bboxSize[3] = {0, 0, 0};            // 单件包围盒（模型空间），长条饰条靠它挡在镜总成之外
};

struct SxModel {
    std::vector<SxPart> parts;
    float center[3] = {0, 0, 0};
    float radius = 1.0f;
    std::string error;

    bool ok() const { return !parts.empty() && error.empty(); }
};

namespace sxgltf {
void setAssetManager(AAssetManager* am);
// 从 APK assets 读取 GLB；返回 false 时 model.error 里有原因
bool loadFromAsset(const std::string& assetPath, SxModel& model);
void release(SxModel& model);
}  // namespace sxgltf
