package com.ns.airscope

import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.opengl.GLES30
import android.opengl.GLES31
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** BOS block matching in a compute shader. Create, use and release on one thread. */
class GpuBos(private val width: Int, private val height: Int) {
    val columns = (width - 2 * MARGIN) / STEP + 1
    val rows = (height - 2 * MARGIN) / STEP + 1
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private val surface: android.opengl.EGLSurface
    private val context: android.opengl.EGLContext
    private val buffers = IntArray(3)
    private val bytes = width * height + width * height / 4
    private val upload = ByteBuffer.allocateDirect(width * height + width * height / 4).order(ByteOrder.nativeOrder())
    private val outputBytes = columns * rows * 16
    private val program: Int

    init {
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1)) { "EGL unavailable" }
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40,
            EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_NONE
        )
        EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0)
        check(count[0] > 0) { "No OpenGL ES 3 config" }
        context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0
        )
        surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
        )
        check(EGL14.eglMakeCurrent(display, surface, surface, context)) { "EGL context failed" }

        val shader = GLES20.glCreateShader(GLES31.GL_COMPUTE_SHADER)
        GLES20.glShaderSource(shader, SOURCE)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        check(status[0] != 0) { GLES20.glGetShaderInfoLog(shader) }
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, shader)
        GLES20.glLinkProgram(program)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        check(status[0] != 0) { GLES20.glGetProgramInfoLog(program) }

        GLES20.glGenBuffers(3, buffers, 0)
        intArrayOf(bytes, bytes, outputBytes).forEachIndexed { i, size ->
            GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, buffers[i])
            GLES20.glBufferData(GLES31.GL_SHADER_STORAGE_BUFFER, size, null, GLES20.GL_DYNAMIC_DRAW)
            GLES30.glBindBufferBase(GLES31.GL_SHADER_STORAGE_BUFFER, i, buffers[i])
        }
    }

    private fun send(index: Int, data: ByteArray) {
        upload.clear()
        upload.put(data)
        val hw = width / 2
        for (y in 0 until height / 2) for (x in 0 until hw) {
            val i = y * 2 * width + x * 2
            val sum = (data[i].toInt() and 255) + (data[i + 1].toInt() and 255) +
                (data[i + width].toInt() and 255) + (data[i + width + 1].toInt() and 255)
            upload.put((sum / 4).toByte())
        }
        upload.flip()
        GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, buffers[index])
        GLES20.glBufferSubData(GLES31.GL_SHADER_STORAGE_BUFFER, 0, bytes, upload)
    }

    fun setReference(luma: ByteArray) = send(1, luma)

    /** Returns dx, dy, confidence and a spare value for each block. */
    fun match(luma: ByteArray): FloatArray {
        send(0, luma)
        GLES20.glUseProgram(program)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "width"), width)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "height"), height)
        GLES20.glUniform2i(GLES20.glGetUniformLocation(program, "grid"), columns, rows)
        GLES31.glDispatchCompute((columns + 7) / 8, (rows + 7) / 8, 1)
        GLES31.glMemoryBarrier(GLES31.GL_BUFFER_UPDATE_BARRIER_BIT)
        GLES20.glBindBuffer(GLES31.GL_SHADER_STORAGE_BUFFER, buffers[2])
        val mapped = GLES30.glMapBufferRange(
            GLES31.GL_SHADER_STORAGE_BUFFER, 0, outputBytes, GLES30.GL_MAP_READ_BIT
        ) as ByteBuffer
        val result = FloatArray(columns * rows * 4)
        mapped.order(ByteOrder.nativeOrder()).asFloatBuffer().get(result)
        GLES30.glUnmapBuffer(GLES31.GL_SHADER_STORAGE_BUFFER)
        return result
    }

    fun release() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglDestroySurface(display, surface)
        EGL14.eglDestroyContext(display, context)
    }

    companion object {
        const val STEP = 8
        const val MARGIN = 32
        private val SOURCE = """#version 310 es
precision highp float;
precision highp int;
layout(local_size_x = 8, local_size_y = 8) in;
layout(std430, binding = 0) readonly buffer Current { uint cur[]; };
layout(std430, binding = 1) readonly buffer Reference { uint base[]; };
layout(std430, binding = 2) writeonly buffer Result { vec4 res[]; };
uniform int width;
uniform int height;
uniform ivec2 grid;
int offsetOf(ivec2 p, int level) { return level == 0 ? p.y * width + p.x : width * height + p.y * (width / 2) + p.x; }
float now(ivec2 p, int level) { int i = offsetOf(p, level); return float((cur[i >> 2] >> uint((i & 3) * 8)) & 255u); }
float old(ivec2 p, int level) { int i = offsetOf(p, level); return float((base[i >> 2] >> uint((i & 3) * 8)) & 255u); }
float cost(ivec2 c, ivec2 d, int level) {
    float sum = 0.0;
    for (int y = -8; y < 8; y += 2)
        for (int x = -8; x < 8; x += 2) {
            ivec2 p = c + ivec2(x, y);
            sum += abs(now(p + d, level) - old(p, level));
        }
    return sum / 64.0;
}
void main() {
    ivec2 id = ivec2(gl_GlobalInvocationID.xy);
    if (id.x >= grid.x || id.y >= grid.y) return;
    ivec2 centre = ivec2(32) + id * 8;
    int slot = id.y * grid.x + id.x;
    float detail = 0.0;
    for (int y = -8; y < 8; y += 2)
        for (int x = -8; x < 8; x += 2) {
            ivec2 p = centre + ivec2(x, y);
            detail += abs(old(p + ivec2(1, 0), 0) - old(p, 0)) + abs(old(p + ivec2(0, 1), 0) - old(p, 0));
        }
    detail /= 64.0;
    if (detail < 3.0) { res[slot] = vec4(0.0); return; }
    // Coarse search on the half-size image (reaches 12 full-size pixels).
    float score[169];
    int best = 84;
    for (int n = 0; n < 169; n++) score[n] = cost(centre / 2, ivec2(n % 13, n / 13) - 6, 1);
    for (int n = 0; n < 169; n++) if (score[n] < score[best]) best = n;
    ivec2 b = ivec2(best % 13, best / 13);
    float second = 255.0;
    for (int n = 0; n < 169; n++)
        if (abs(n % 13 - b.x) > 1 || abs(n / 13 - b.y) > 1) second = min(second, score[n]);
    float unique_ = (second - score[best]) / max(second, 0.001);
    bool edge = b.x == 0 || b.x == 12 || b.y == 0 || b.y == 12;
    // Fine search around the coarse answer.
    ivec2 start = (b - 6) * 2;
    float fine[25];
    int top = 12;
    for (int n = 0; n < 25; n++) fine[n] = cost(centre, start + ivec2(n % 5, n / 5) - 2, 0);
    for (int n = 0; n < 25; n++) if (fine[n] < fine[top]) top = n;
    ivec2 t = ivec2(top % 5, top / 5);
    edge = edge || t.x == 0 || t.x == 4 || t.y == 0 || t.y == 4;
    vec2 move = vec2(start + t - 2);
    if (!edge) {
        float l = fine[top - 1], r = fine[top + 1], q = l - 2.0 * fine[top] + r;
        if (q > 0.001) move.x += 0.5 * (l - r) / q;
        float u = fine[top - 5], v = fine[top + 5], w = u - 2.0 * fine[top] + v;
        if (w > 0.001) move.y += 0.5 * (u - v) / w;
    }
    // Reject matches at the search limit, ambiguous ones and poor fits.
    bool good = !edge && unique_ > 0.12 && fine[top] < 20.0;
    res[slot] = vec4(move, good ? unique_ : 0.0, 0.0);
}
"""
    }
}
