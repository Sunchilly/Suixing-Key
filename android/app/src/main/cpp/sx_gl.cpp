// 随行 · 3D 渲染内核（C++ / NDK，GLES2）
// EGL 自建上下文 + glTF(GLB) 模型渲染；模型来自 assets/3D/*.glb（构建时由 build 脚本同步）
#include <jni.h>
#include <android/native_window_jni.h>
#include <android/asset_manager_jni.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <cmath>
#include <cstring>
#include <mutex>
#include <vector>
#include <android/log.h>

#include "sx_gltf.h"

#define LOG_TAG "sxgl"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// 渲染线程 / UI 线程（surface 生命周期）互斥：离开这把锁才允许碰 EGL 与 GL
std::mutex g_lock;

EGLDisplay g_display = EGL_NO_DISPLAY;
EGLSurface g_surface = EGL_NO_SURFACE;
EGLContext g_context = EGL_NO_CONTEXT;
EGLConfig g_config = nullptr;
ANativeWindow* g_window = nullptr;

GLuint g_program = 0;
GLint uMvp = -1, uModel = -1, uHasTex = -1, uTex = -1, uTint = -1, uPaint = -1;
int g_width = 1, g_height = 1;

SxModel g_model;
bool g_modelLoaded = false;

// 车漆：把无纹理、亮度较高的外观件整体染色（判定始终基于原始 baseColorFactor，
// 所以选黑色漆也不会因为“变暗”而丢掉判定）
float g_paint[3] = {0.957f, 0.961f, 0.969f};
bool g_paintOn = false;
int g_paintVerts = 0;  // 车漆件的顶点总数，用来算面积阈值

// 云母磨砂背景（全屏渐变 + 颗粒 + 车底柔影），由 Kotlin 侧按明暗主题给色
GLuint g_bgProgram = 0;
GLuint g_bgVbo = 0;
GLint bgRes = -1, bgCenter = -1, bgEdge = -1, bgShadow = -1;
float g_bgCenter[3] = {0.964f, 0.968f, 0.976f};
float g_bgEdge[3] = {0.845f, 0.868f, 0.902f};
float g_bgShadow = 1.f;

float g_yaw = -0.6f;
float g_pitch = 0.32f;
float g_spin = 0.f;
float g_scale = 1.f;

// 视角限位：只看车头半圈（±60°）。转到背面会看到尾门与后牌照贴片的接缝，
// 索性不给转到车尾：既避开穿模，也更像官方那种"看车头"的展示视角
const float kYawMin = -1.05f;
const float kYawMax = 1.05f;

// 后视镜折合：锁车时镜壳收起（0=展开 1=折合），按 dt 平滑过渡
float g_mirrorTarget = 0.f;
float g_mirrorAnim = 0.f;

// ── 车牌照贴片：Kotlin 生成「蓝底白字」Bitmap 传下来，贴在前后保险杠的牌照位 ──
GLuint g_plateProgram = 0;
GLuint g_plateTex = 0;
GLuint g_plateVbo = 0;
GLint platMvp = -1, platTex = -1, platTexOn = -1;
int g_plateW = 0, g_plateH = 0;
bool g_plateOn = false;
std::vector<unsigned int> g_platePixels;   // 待上传的 ARGB 像素（UI 线程写入）
bool g_plateDirty = false;
int g_platePendW = 0, g_platePendH = 0;

// ── 极简矩阵（列主序，直接喂 glUniformMatrix4fv）──
void matIdentity(float* m) {
    std::memset(m, 0, 16 * sizeof(float));
    m[0] = m[5] = m[10] = m[15] = 1.f;
}

void matPerspective(float* m, float fovyDeg, float aspect, float zn, float zf) {
    const float f = 1.f / std::tan(fovyDeg * 3.14159265f / 360.f);
    std::memset(m, 0, 16 * sizeof(float));
    m[0] = f / aspect;
    m[5] = f;
    m[10] = (zf + zn) / (zn - zf);
    m[11] = -1.f;
    m[14] = (2.f * zf * zn) / (zn - zf);
}

float dot3(const float* a, const float* b) { return a[0] * b[0] + a[1] * b[1] + a[2] * b[2]; }
void cross3(const float* a, const float* b, float* out) {
    out[0] = a[1] * b[2] - a[2] * b[1];
    out[1] = a[2] * b[0] - a[0] * b[2];
    out[2] = a[0] * b[1] - a[1] * b[0];
}
void norm3(float* v) {
    const float l = std::sqrt(dot3(v, v));
    if (l > 1e-6f) { v[0] /= l; v[1] /= l; v[2] /= l; }
}

void matLookAt(float* m, const float* eye, const float* center, const float* up) {
    float f[3] = {center[0] - eye[0], center[1] - eye[1], center[2] - eye[2]};
    norm3(f);
    float s[3];
    cross3(f, up, s);
    norm3(s);
    float u[3];
    cross3(s, f, u);
    matIdentity(m);
    m[0] = s[0]; m[4] = s[1]; m[8] = s[2];
    m[1] = u[0]; m[5] = u[1]; m[9] = u[2];
    m[2] = -f[0]; m[6] = -f[1]; m[10] = -f[2];
    m[12] = -dot3(s, eye);
    m[13] = -dot3(u, eye);
    m[14] = dot3(f, eye);
}

void matMul(float* out, const float* a, const float* b) {
    float r[16];
    for (int c = 0; c < 4; c++) {
        for (int row = 0; row < 4; row++) {
            float sum = 0.f;
            for (int k = 0; k < 4; k++) sum += a[k * 4 + row] * b[c * 4 + k];
            r[c * 4 + row] = sum;
        }
    }
    std::memcpy(out, r, sizeof(r));
}

// ── 车身可动件：门/尾门绕枢轴旋转、车窗玻璃下移 ──
// 位定义与 Kotlin 侧 SxGlView.setOpen 一致：0~3 门（左前/右前/左后/右后），4 尾门，5~8 车窗
int g_openMask = 0;
float g_openAnim[9] = {0.f, 0.f, 0.f, 0.f, 0.f, 0.f, 0.f, 0.f, 0.f};

/** 绕枢轴旋转：out = T(p) * R * T(-p)，axis 0=X 1=Y */
void matPivotRot(float* out, const float* p, float ang, int axis) {
    float c = std::cos(ang), s = std::sin(ang);
    float r[16];
    matIdentity(r);
    if (axis == 1) {  // Y
        r[0] = c; r[2] = -s; r[8] = s; r[10] = c;
    } else {          // X
        r[5] = c; r[6] = s; r[9] = -s; r[10] = c;
    }
    float shift[16], back[16];
    matIdentity(shift); shift[12] = p[0]; shift[13] = p[1]; shift[14] = p[2];
    matIdentity(back);  back[12] = -p[0]; back[13] = -p[1]; back[14] = -p[2];
    float tmp[16];
    matMul(tmp, shift, r);
    matMul(out, tmp, back);
}

/** 平移（模型空间） */
void matTranslate(float* out, float dx, float dy, float dz) {
    matIdentity(out);
    out[12] = dx; out[13] = dy; out[14] = dz;
}

const char* kVs = R"(
attribute vec3 aPos;
attribute vec3 aNrm;
attribute vec2 aUv;
uniform mat4 uMvp;
uniform mat4 uModel;
varying vec3 vN;
varying vec2 vUv;
void main() {
    vN = mat3(uModel) * aNrm;
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
)";

const char* kFs = R"(
precision mediump float;
varying vec3 vN;
varying vec2 vUv;
uniform sampler2D uTex;
uniform float uHasTex;
uniform vec3 uTint;
uniform float uPaint;
void main() {
    vec3 N = normalize(vN);
    vec3 L1 = normalize(vec3(0.42, 0.86, 0.52));
    vec3 L2 = normalize(vec3(-0.55, 0.32, -0.45));
    vec3 H = normalize(L1 + vec3(0.0, 0.15, 0.9));
    float d1 = max(dot(N, L1), 0.0);
    float d2 = max(dot(N, L2), 0.0);
    vec3 tx = texture2D(uTex, vUv).rgb;
    // 漆面：纹理只提供金属颗粒/细节，漆色主导；再叠一道宽高光，黑漆也能看出曲面
    vec3 paintCol = mix(tx * uTint, uTint, 0.62);
    vec3 base = uHasTex > 0.5 ? mix(tx, paintCol, uPaint) : uTint;
    vec3 col = base * (0.40 + 0.66 * d1 + 0.24 * d2);
    float spec = pow(max(dot(N, H), 0.0), 26.0);
    float gloss = pow(max(dot(N, H), 0.0), 5.0);
    col += vec3(0.60, 0.68, 0.80) * spec * 0.38;
    col += vec3(0.66, 0.74, 0.88) * gloss * uPaint * 0.30;
    col += base * uPaint * 0.06;
    gl_FragColor = vec4(col, 1.0);
}
)";

GLuint compileShader(GLenum type, const char* src) {
    GLuint sh = glCreateShader(type);
    glShaderSource(sh, 1, &src, nullptr);
    glCompileShader(sh);
    GLint ok = 0;
    glGetShaderiv(sh, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(sh, sizeof(log), nullptr, log);
        LOGE("shader 编译失败: %s", log);
        glDeleteShader(sh);
        return 0;
    }
    return sh;
}

// ── 云母磨砂背景：中心亮、边缘压暗、细颗粒 + 车底柔影 ──
const char* kBgVs = R"(
attribute vec2 aPos;
varying vec2 vUv;
void main() {
    vUv = aPos * 0.5 + 0.5;
    gl_Position = vec4(aPos, 0.0, 1.0);
}
)";

const char* kBgFs = R"(
precision mediump float;
varying vec2 vUv;
uniform vec2 uRes;
uniform vec3 uCenter;
uniform vec3 uEdge;
uniform float uShadow;
void main() {
    vec2 p = vUv - vec2(0.5, 0.58);
    p.x *= uRes.x / max(uRes.y, 1.0);
    float d = length(p * vec2(0.86, 1.0));
    vec3 col = mix(uCenter, uEdge, smoothstep(0.05, 0.92, d));
    // 顶部一层极淡雾光，模拟磨砂玻璃受光
    col += vec3(0.030, 0.033, 0.040) * smoothstep(0.65, 0.0, length(vUv - vec2(0.5, 0.96)));
    // 云母颗粒
    float n = fract(sin(dot(gl_FragCoord.xy, vec2(12.9898, 78.233))) * 43758.5453);
    col += (n - 0.5) * 0.018;
    // 车底柔和投影
    vec2 q = (vUv - vec2(0.5, 0.315)) / vec2(0.36, 0.085);
    col -= vec3(0.085, 0.090, 0.100) * smoothstep(1.0, 0.05, length(q)) * uShadow;
    gl_FragColor = vec4(col, 1.0);
}
)";

bool ensureBgProgram() {
    if (g_bgProgram) return true;
    GLuint vs = compileShader(GL_VERTEX_SHADER, kBgVs);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, kBgFs);
    if (!vs || !fs) return false;
    g_bgProgram = glCreateProgram();
    glAttachShader(g_bgProgram, vs);
    glAttachShader(g_bgProgram, fs);
    glLinkProgram(g_bgProgram);
    GLint ok = 0;
    glGetProgramiv(g_bgProgram, GL_LINK_STATUS, &ok);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(g_bgProgram, sizeof(log), nullptr, log);
        LOGE("背景 program 链接失败: %s", log);
        g_bgProgram = 0;
        return false;
    }
    bgRes = glGetUniformLocation(g_bgProgram, "uRes");
    bgCenter = glGetUniformLocation(g_bgProgram, "uCenter");
    bgEdge = glGetUniformLocation(g_bgProgram, "uEdge");
    bgShadow = glGetUniformLocation(g_bgProgram, "uShadow");

    const float quad[] = {-1.f, -1.f, 1.f, -1.f, -1.f, 1.f, 1.f, 1.f};
    glGenBuffers(1, &g_bgVbo);
    glBindBuffer(GL_ARRAY_BUFFER, g_bgVbo);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_STATIC_DRAW);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    return true;
}

void drawBackground() {
    if (!ensureBgProgram()) return;
    glDisable(GL_DEPTH_TEST);
    glUseProgram(g_bgProgram);
    glUniform2f(bgRes, (float) g_width, (float) g_height);
    glUniform3f(bgCenter, g_bgCenter[0], g_bgCenter[1], g_bgCenter[2]);
    glUniform3f(bgEdge, g_bgEdge[0], g_bgEdge[1], g_bgEdge[2]);
    glUniform1f(bgShadow, g_bgShadow);
    GLint aPos = glGetAttribLocation(g_bgProgram, "aPos");
    glBindBuffer(GL_ARRAY_BUFFER, g_bgVbo);
    glEnableVertexAttribArray((GLuint) aPos);
    glVertexAttribPointer((GLuint) aPos, 2, GL_FLOAT, GL_FALSE, 2 * sizeof(float), (const void*) 0);
    glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    glDisableVertexAttribArray((GLuint) aPos);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}

// display / context 只建一次；surface 随 SurfaceView 生命周期重建（切页、锁屏都会销毁重建）
bool ensureEgl() {
    if (!g_window) return false;

    if (g_display == EGL_NO_DISPLAY) {
        g_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (g_display == EGL_NO_DISPLAY) { LOGE("eglGetDisplay 失败"); return false; }
        if (!eglInitialize(g_display, nullptr, nullptr)) {
            LOGE("eglInitialize 失败");
            g_display = EGL_NO_DISPLAY;
            return false;
        }

        const EGLint cfgAttrs[] = {
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_DEPTH_SIZE, 24,
            EGL_NONE
        };
        EGLint num = 0;
        if (!eglChooseConfig(g_display, cfgAttrs, &g_config, 1, &num) || num < 1) {
            LOGE("eglChooseConfig 失败");
            g_config = nullptr;
            return false;
        }

        const EGLint ctxAttrs[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
        g_context = eglCreateContext(g_display, g_config, EGL_NO_CONTEXT, ctxAttrs);
        if (g_context == EGL_NO_CONTEXT) { LOGE("eglCreateContext 失败"); return false; }
    }

    if (g_surface == EGL_NO_SURFACE) {
        if (!g_config) return false;
        g_surface = eglCreateWindowSurface(g_display, g_config, g_window, nullptr);
        if (g_surface == EGL_NO_SURFACE) { LOGE("eglCreateWindowSurface 失败"); return false; }
        if (!eglMakeCurrent(g_display, g_surface, g_surface, g_context)) {
            LOGE("eglMakeCurrent 失败");
            return false;
        }
        LOGI("EGL 就绪 %dx%d", g_width, g_height);
    } else if (eglGetCurrentContext() == EGL_NO_CONTEXT) {
        if (!eglMakeCurrent(g_display, g_surface, g_surface, g_context)) return false;
    }
    return true;
}

bool ensureProgram() {
    if (g_program) return true;
    GLuint vs = compileShader(GL_VERTEX_SHADER, kVs);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, kFs);
    if (!vs || !fs) return false;
    g_program = glCreateProgram();
    glAttachShader(g_program, vs);
    glAttachShader(g_program, fs);
    glLinkProgram(g_program);
    GLint ok = 0;
    glGetProgramiv(g_program, GL_LINK_STATUS, &ok);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(g_program, sizeof(log), nullptr, log);
        LOGE("program 链接失败: %s", log);
        g_program = 0;
        return false;
    }
    uMvp = glGetUniformLocation(g_program, "uMvp");
    uModel = glGetUniformLocation(g_program, "uModel");
    uHasTex = glGetUniformLocation(g_program, "uHasTex");
    uTex = glGetUniformLocation(g_program, "uTex");
    uTint = glGetUniformLocation(g_program, "uTint");
    uPaint = glGetUniformLocation(g_program, "uPaint");
    return true;
}

// 车牌照贴片：不受光照，直接出纹理颜色（牌照本来就该亮）
const char* kPlateVs = R"(
attribute vec3 aPos;
attribute vec2 aUv;
uniform mat4 uMvp;
varying vec2 vUv;
void main() {
    vUv = aUv;
    gl_Position = uMvp * vec4(aPos, 1.0);
}
)";

const char* kPlateFs = R"(
precision mediump float;
varying vec2 vUv;
uniform sampler2D uTex;
void main() {
    gl_FragColor = vec4(texture2D(uTex, vUv).rgb, 1.0);
}
)";

bool ensurePlateProgram() {
    if (g_plateProgram) return true;
    GLuint vs = compileShader(GL_VERTEX_SHADER, kPlateVs);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, kPlateFs);
    if (!vs || !fs) return false;
    g_plateProgram = glCreateProgram();
    glAttachShader(g_plateProgram, vs);
    glAttachShader(g_plateProgram, fs);
    glLinkProgram(g_plateProgram);
    GLint ok = 0;
    glGetProgramiv(g_plateProgram, GL_LINK_STATUS, &ok);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (!ok) {
        LOGE("车牌 program 链接失败");
        g_plateProgram = 0;
        return false;
    }
    platMvp = glGetUniformLocation(g_plateProgram, "uMvp");
    platTex = glGetUniformLocation(g_plateProgram, "uTex");
    if (!g_plateVbo) glGenBuffers(1, &g_plateVbo);
    return true;
}

// 渲染线程里做真正的纹理上传（ARGB int → RGBA 字节，GLES2 没有 GL_BGRA）
void uploadPlateIfDirty() {
    if (!g_plateDirty) return;
    g_plateDirty = false;
    if (g_platePixels.empty() || g_platePendW <= 0 || g_platePendH <= 0) return;
    std::vector<unsigned char> rgba((size_t) g_platePendW * g_platePendH * 4);
    for (size_t i = 0; i < g_platePixels.size(); i++) {
        const unsigned int p = g_platePixels[i];
        rgba[i * 4 + 0] = (unsigned char) ((p >> 16) & 0xFF);
        rgba[i * 4 + 1] = (unsigned char) ((p >> 8) & 0xFF);
        rgba[i * 4 + 2] = (unsigned char) (p & 0xFF);
        rgba[i * 4 + 3] = (unsigned char) ((p >> 24) & 0xFF);
    }
    if (!g_plateTex) glGenTextures(1, &g_plateTex);
    glBindTexture(GL_TEXTURE_2D, g_plateTex);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, g_platePendW, g_platePendH, 0,
                 GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
    g_plateW = g_platePendW;
    g_plateH = g_platePendH;
    g_plateOn = true;
    LOGI("车牌纹理已上传 %dx%d", g_plateW, g_plateH);
}

// 前牌照一块：位置按 C281 的包围盒标定（车头朝 +z）。
// 车尾不贴牌照——尾门是曲面、贴片会穿模，视角也限制在车头半圈，看不到车尾。
void drawPlateQuads(const float* mvp) {
    if (!g_plateOn || !g_plateTex) return;
    if (!ensurePlateProgram()) return;
    glUseProgram(g_plateProgram);
    glUniformMatrix4fv(platMvp, 1, GL_FALSE, mvp);
    glActiveTexture(GL_TEXTURE0);
    glBindTexture(GL_TEXTURE_2D, g_plateTex);
    glUniform1i(platTex, 0);
    glBindBuffer(GL_ARRAY_BUFFER, g_plateVbo);
    glDisable(GL_CULL_FACE);
    const float hw = 0.22f, hh = 0.07f;   // 真牌 440×140mm，纹理同比例，避免字被拉扁/裁掉
    const float fz = 2.34f, fy = 0.46f;
    const float front[6][5] = {
        {-hw, fy - hh, fz, 0, 1}, {hw, fy - hh, fz, 1, 1}, {hw, fy + hh, fz, 1, 0},
        {-hw, fy - hh, fz, 0, 1}, {hw, fy + hh, fz, 1, 0}, {-hw, fy + hh, fz, 0, 0}
    };
    GLuint posLoc = (GLuint) glGetAttribLocation(g_plateProgram, "aPos");
    GLuint uvLoc = (GLuint) glGetAttribLocation(g_plateProgram, "aUv");
    glBufferData(GL_ARRAY_BUFFER, 6 * 5 * sizeof(float), &front[0][0], GL_DYNAMIC_DRAW);
    glEnableVertexAttribArray(posLoc);
    glVertexAttribPointer(posLoc, 3, GL_FLOAT, GL_FALSE, 5 * sizeof(float), (void*) 0);
    glEnableVertexAttribArray(uvLoc);
    glVertexAttribPointer(uvLoc, 2, GL_FLOAT, GL_FALSE, 5 * sizeof(float),
                          (void*) (3 * sizeof(float)));
    glDrawArrays(GL_TRIANGLES, 0, 6);
    glDisableVertexAttribArray(posLoc);
    glDisableVertexAttribArray(uvLoc);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
    glEnable(GL_CULL_FACE);
}

void releaseEgl() {
    if (g_display != EGL_NO_DISPLAY) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        if (g_surface != EGL_NO_SURFACE) eglDestroySurface(g_display, g_surface);
        if (g_context != EGL_NO_CONTEXT) eglDestroyContext(g_display, g_context);
        eglTerminate(g_display);
    }
    g_display = EGL_NO_DISPLAY;
    g_surface = EGL_NO_SURFACE;
    g_context = EGL_NO_CONTEXT;
}

// 车漆件判定：直接看 GLB 的材质名（C281_CarPaint / C281_GreyCarPaint / *_N_Body_Ext）
// 黑漆件（BlackCarPaint：黑顶、后视镜壳）保持原色，避免选红漆把黑顶也刷红
bool isBodyPaint(const SxPart& part) {
    if (part.matName.empty()) return false;
    const std::string& n = part.matName;
    if (n.find("BlackCarPaint") != std::string::npos) return false;
    if (n.find("CarPaint") != std::string::npos) return true;
    if (n.find("Body_Ext") != std::string::npos) return true;
    return false;
}

// 兜底：模型未就绪时画一个中性底板，避免整块纯黑
void drawFallback() {
    glClearColor(0.043f, 0.055f, 0.078f, 1.0f);
}

}  // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetWindow(JNIEnv* env, jclass, jobject surface) {
    std::lock_guard<std::mutex> lk(g_lock);
    // 先拆掉旧 surface：SurfaceView 切页/锁屏会销毁窗口，继续往旧窗口画就是 SIGSEGV
    if (g_display != EGL_NO_DISPLAY && g_surface != EGL_NO_SURFACE) {
        eglMakeCurrent(g_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
        eglDestroySurface(g_display, g_surface);
        g_surface = EGL_NO_SURFACE;
    }
    if (g_window) { ANativeWindow_release(g_window); g_window = nullptr; }
    if (surface) {
        g_window = ANativeWindow_fromSurface(env, surface);
        LOGI("surface 已挂载");
    } else {
        LOGI("surface 已卸载");
    }
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetAssetManager(JNIEnv* env, jclass, jobject am) {
    AAssetManager* mgr = AAssetManager_fromJava(env, am);
    sxgltf::setAssetManager(mgr);
}

JNIEXPORT jstring JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeLoadModel(JNIEnv* env, jclass, jstring path) {
    const char* p = path ? env->GetStringUTFChars(path, nullptr) : nullptr;
    if (!p) return env->NewStringUTF("模型路径为空");
    std::lock_guard<std::mutex> lk(g_lock);
    if (!ensureEgl() || !ensureProgram()) {
        env->ReleaseStringUTFChars(path, p);
        return env->NewStringUTF("GL 上下文未就绪");
    }
    sxgltf::release(g_model);
    g_modelLoaded = sxgltf::loadFromAsset(p, g_model);
    env->ReleaseStringUTFChars(path, p);

    if (!g_modelLoaded) {
        return env->NewStringUTF(g_model.error.c_str());
    }
    // 把模型缩放到半径 1 的观察空间
    g_scale = 1.6f / g_model.radius;
    g_yaw = -0.6f;
    g_pitch = 0.14f;
    // 车漆件面积基准：取所有候选件的顶点总数，供 isBodyPaint 过滤细碎件
    g_paintVerts = 0;
    for (const SxPart& part : g_model.parts) {
        if (part.tex) continue;
        const float mx = std::fmax(part.tint[0], std::fmax(part.tint[1], part.tint[2]));
        const float mn = std::fmin(part.tint[0], std::fmin(part.tint[1], part.tint[2]));
        if (mx > 0.25f && mx - mn <= 0.22f) g_paintVerts += part.vertexCount;
    }
    LOGI("车漆候选顶点 %d / 总 %zu 件", g_paintVerts, g_model.parts.size());
    return nullptr;
}

JNIEXPORT jboolean JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeModelReady(JNIEnv*, jclass) {
    return g_modelLoaded ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeResize(JNIEnv*, jclass, jint w, jint h) {
    std::lock_guard<std::mutex> lk(g_lock);
    g_width = w > 0 ? w : 1;
    g_height = h > 0 ? h : 1;
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeRender(JNIEnv*, jclass, jfloat dtSeconds) {
    std::lock_guard<std::mutex> lk(g_lock);
    if (!g_window) return;
    if (!ensureEgl() || !ensureProgram()) return;

    glViewport(0, 0, g_width, g_height);
    glClear(GL_DEPTH_BUFFER_BIT);
    drawBackground();
    uploadPlateIfDirty();

    if (!g_modelLoaded || g_model.parts.empty()) {
        eglSwapBuffers(g_display, g_surface);
        return;
    }

    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);

    // 车模不自动转：只在用户拖动时改变视角（g_yaw 由 nativeTouch 直接改）
    const float yaw = g_yaw;
    const float pitch = g_pitch;
    const float dist = 4.6f;

    float eye[3] = {
        std::sin(yaw) * std::cos(pitch) * dist,
        std::sin(pitch) * dist,
        std::cos(yaw) * std::cos(pitch) * dist
    };
    float target[3] = {0.f, 0.f, 0.f};
    float up[3] = {0.f, 1.f, 0.f};

    float proj[16], view[16], mvp[16], model[16];
    matPerspective(proj, 32.f, (float) g_width / (float) g_height, 0.1f, 60.f);
    matLookAt(view, eye, target, up);

    matIdentity(model);
    const float cx = -g_model.center[0] * g_scale;
    const float cy = -g_model.center[1] * g_scale;
    const float cz = -g_model.center[2] * g_scale;
    model[0] = g_scale; model[5] = g_scale; model[10] = g_scale;
    model[12] = cx; model[13] = cy; model[14] = cz;

    float vp[16];
    matMul(vp, proj, view);
    matMul(mvp, vp, model);

    glUseProgram(g_program);
    glUniformMatrix4fv(uMvp, 1, GL_FALSE, mvp);
    glUniformMatrix4fv(uModel, 1, GL_FALSE, model);
    glUniform3f(uTint, 0.86f, 0.88f, 0.92f);
    glUniform1i(uTex, 0);
    glActiveTexture(GL_TEXTURE0);

    // 门/窗开合：向目标状态平滑过渡，避免车况一刷新就“啪”地跳过去
    const float k = std::min(1.f, dtSeconds * 6.f);
    for (int i = 0; i < 9; i++) {
        const float target = (g_openMask & (1 << i)) ? 1.f : 0.f;
        g_openAnim[i] += (target - g_openAnim[i]) * k;
    }
    // 后视镜折合也用同一套平滑，别锁车瞬间“啪”地合上
    g_mirrorAnim += (g_mirrorTarget - g_mirrorAnim) * std::min(1.f, dtSeconds * 5.f);

    GLint aPos = glGetAttribLocation(g_program, "aPos");
    GLint aNrm = glGetAttribLocation(g_program, "aNrm");
    GLint aUv = glGetAttribLocation(g_program, "aUv");

    for (const SxPart& part : g_model.parts) {
        glUniformMatrix4fv(uMvp, 1, GL_FALSE, mvp);
        glUniformMatrix4fv(uModel, 1, GL_FALSE, model);
        glBindBuffer(GL_ARRAY_BUFFER, part.vbo);
        const GLsizei stride = 8 * sizeof(float);
        if (aPos >= 0) {
            glEnableVertexAttribArray((GLuint) aPos);
            glVertexAttribPointer((GLuint) aPos, 3, GL_FLOAT, GL_FALSE, stride, (const void*) 0);
        }
        if (aNrm >= 0) {
            glEnableVertexAttribArray((GLuint) aNrm);
            glVertexAttribPointer((GLuint) aNrm, 3, GL_FLOAT, GL_FALSE, stride,
                                  (const void*) (3 * sizeof(float)));
        }
        if (aUv >= 0) {
            glEnableVertexAttribArray((GLuint) aUv);
            glVertexAttribPointer((GLuint) aUv, 2, GL_FLOAT, GL_FALSE, stride,
                                  (const void*) (6 * sizeof(float)));
        }
        glUniform3f(uTint, part.tint[0], part.tint[1], part.tint[2]);
        glUniform1f(uPaint, 0.f);
        if (g_paintOn && isBodyPaint(part)) {
            glUniform3f(uTint, g_paint[0], g_paint[1], g_paint[2]);
            glUniform1f(uPaint, 1.f);
        }
        if (part.tex) {
            glBindTexture(GL_TEXTURE_2D, part.tex);
            glUniform1f(uHasTex, 1.f);
        } else {
            glUniform1f(uHasTex, 0.f);
        }

        // 可动件：镜子先绕镜座折合，再跟所属门/尾门一起绕枢轴转；窗玻璃先下移
        if (part.winId || part.doorId || part.mirrorId) {
            const int doorIdx = part.doorId ? (part.doorId - 1) : -1;
            float local[16], tmp[16], r[16];
            matIdentity(local);
            if (part.winId) {
                const float dy = -0.42f * g_openAnim[4 + part.winId];
                matTranslate(tmp, 0.f, dy, 0.f);
                matMul(local, local, tmp);
            }
            if (part.mirrorId && g_mirrorAnim > 0.001f) {
                // 模型里左镜沿 +x 伸出、右镜沿 -x 伸出，折合要往车尾（-z）收：
                // 绕 +Y 转 +81° 把 +x 带到 -z，右镜取反
                const float ang = (part.mirrorId == 1 ? -1.f : 1.f) * 1.15f * g_mirrorAnim;
                matPivotRot(r, part.mirrorPivot, ang, 1);
                matMul(local, r, local);
            }
            if (part.doorId) {
                const float anim = g_openAnim[doorIdx];
                if (part.doorId == 5) {
                    matPivotRot(r, part.pivot, -1.02f * anim, 0);   // 尾门上翻
                } else {
                    const bool left = (part.doorId == 1 || part.doorId == 3);
                    matPivotRot(r, part.pivot, (left ? 0.66f : -0.66f) * anim, 1);
                }
                matMul(local, r, local);
            }
            float modelPart[16], mvpPart[16];
            matMul(modelPart, model, local);
            matMul(mvpPart, vp, modelPart);
            glUniformMatrix4fv(uMvp, 1, GL_FALSE, mvpPart);
            glUniformMatrix4fv(uModel, 1, GL_FALSE, modelPart);
        }

        if (part.indexed) {
            glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, part.ibo);
            glDrawElements(GL_TRIANGLES, part.indexCount, GL_UNSIGNED_INT, nullptr);
        } else {
            glDrawArrays(GL_TRIANGLES, 0, part.vertexCount);
        }
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
    }

    // 牌照贴片最后画（车身已经画完，深度测试还在，贴在保险杠表面）
    drawPlateQuads(mvp);
    glDisable(GL_DEPTH_TEST);

    static bool logged = false;
    if (!logged) {
        logged = true;
        int pp = 0;
        int mm = 0;
        for (const SxPart& p : g_model.parts) {
            if (isBodyPaint(p)) pp++;
            if (p.mirrorId) {
                mm++;
                LOGI("镜件：id=%d mat=%s verts=%d box=%.2f,%.2f,%.2f c=%.2f,%.2f,%.2f", p.mirrorId,
                     p.matName.c_str(), p.vertexCount, p.bboxSize[0], p.bboxSize[1], p.bboxSize[2],
                     p.centroid[0], p.centroid[1], p.centroid[2]);
            }
        }
        LOGI("首帧：parts=%zu 漆件=%d 后视镜件=%d paintOn=%d rgb=%.2f,%.2f,%.2f glError=0x%x size=%dx%d",
             g_model.parts.size(), pp, mm, (int) g_paintOn, g_paint[0], g_paint[1], g_paint[2],
             glGetError(), g_width, g_height);
    }

    eglSwapBuffers(g_display, g_surface);
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetOpen(JNIEnv*, jclass, jint mask) {
    std::lock_guard<std::mutex> lk(g_lock);
    g_openMask = mask;
}

// 后视镜折合：true=收起（车辆已上锁），false=展开
JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetMirrorFold(JNIEnv*, jclass, jboolean folded) {
    std::lock_guard<std::mutex> lk(g_lock);
    g_mirrorTarget = (folded == JNI_TRUE) ? 1.f : 0.f;
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetPaint(JNIEnv*, jclass, jfloat r, jfloat g, jfloat b,
                                                    jboolean on) {
    std::lock_guard<std::mutex> lk(g_lock);
    g_paint[0] = r; g_paint[1] = g; g_paint[2] = b;
    g_paintOn = on == JNI_TRUE;
    LOGI("车漆 → %.3f %.3f %.3f on=%d", r, g, b, (int) g_paintOn);
}

// 车牌纹理：Kotlin 端画好 Bitmap 转成 ARGB 像素数组传进来，
// 真正的 GL 上传放到渲染线程里做（UI 线程没有 current context，直接 glTexImage2D 会崩）
JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetPlatePixels(JNIEnv* env, jclass, jintArray arr,
                                                          jint w, jint h) {
    std::lock_guard<std::mutex> lk(g_lock);
    if (!arr || w <= 0 || h <= 0) {
        g_plateDirty = false;
        g_platePixels.clear();
        g_plateOn = false;
        return;
    }
    const jsize n = env->GetArrayLength(arr);
    if (n < w * h) return;
    std::vector<unsigned int> buf((size_t) (w * h));
    env->GetIntArrayRegion(arr, 0, (jsize) (w * h), (jint*) buf.data());
    g_platePixels.swap(buf);
    g_platePendW = w;
    g_platePendH = h;
    g_plateDirty = true;
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeSetBackground(JNIEnv*, jclass,
                                                         jfloat cr, jfloat cg, jfloat cb,
                                                         jfloat er, jfloat eg, jfloat eb,
                                                         jfloat shadow) {
    std::lock_guard<std::mutex> lk(g_lock);
    g_bgCenter[0] = cr; g_bgCenter[1] = cg; g_bgCenter[2] = cb;
    g_bgEdge[0] = er; g_bgEdge[1] = eg; g_bgEdge[2] = eb;
    g_bgShadow = shadow;
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeTouch(JNIEnv*, jclass, jfloat dx, jfloat dy) {
    g_yaw -= dx * 0.012f;   // 跟手：手指往右滑，车跟着往右转（原来方向是反的）
    // 只给车头半圈，别转到看到车尾（尾门与牌照位接缝会穿模）
    if (g_yaw < kYawMin) g_yaw = kYawMin;
    if (g_yaw > kYawMax) g_yaw = kYawMax;
    // 俯仰限制在 -3°~+31°，避免被拖成俯视/仰视看不出车身
    g_pitch = std::fmax(-0.05f, std::fmin(0.55f, g_pitch + dy * 0.010f));
    // 只动视角，不清门/窗开合状态（否则拖一下车模，3D 车门就自己关上了）
}

JNIEXPORT void JNICALL
Java_com_changan_carctrl_gl_SxGlView_nativeRelease(JNIEnv*, jclass) {
    std::lock_guard<std::mutex> lk(g_lock);
    sxgltf::release(g_model);
    g_modelLoaded = false;
    releaseEgl();
    // 上下文销毁后 GL 名字全部失效，必须清零，否则下次 ensureProgram 会拿到悬空 program
    g_program = 0;
    g_bgProgram = 0;
    g_bgVbo = 0;
    g_plateProgram = 0;
    g_plateTex = 0;
    g_plateVbo = 0;
    g_plateOn = false;
    uMvp = uModel = uHasTex = uTex = uTint = uPaint = -1;
    platMvp = platTex = platTexOn = -1;
    g_config = nullptr;
    if (g_window) { ANativeWindow_release(g_window); g_window = nullptr; }
    LOGI("渲染内核已释放");
}

}  // extern "C"
