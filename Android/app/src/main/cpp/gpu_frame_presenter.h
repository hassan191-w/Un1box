#pragma once

#include <android/native_window.h>
#include <android/log.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#include <algorithm>
#include <cstdint>
#include <cstring>
#include <iterator>
#include <string>
#include <vector>

class GpuFramePresenter {
public:
    GpuFramePresenter() = default;
    ~GpuFramePresenter() { shutdown(); }
    GpuFramePresenter(const GpuFramePresenter &) = delete;
    GpuFramePresenter &operator=(const GpuFramePresenter &) = delete;

    // Render only. Swap is separate so the caller can retain its frame pacing.
    bool render(ANativeWindow *window, uint64_t generation,
                const uint8_t *pixels, uint32_t width, uint32_t height,
                uint32_t stride, bool nearest, int &outWidth, int &outHeight) {
        if (!window || !pixels || !width || !height || stride < width * 4) return false;
        if (window_ != window || generation_ != generation) {
            detachSurface();
            if (!initializeDisplay()) return false;
            const EGLint surfaceAttrs[] = { EGL_NONE };
            ANativeWindow_acquire(window);
            EGLSurface next = eglCreateWindowSurface(display_, config_, window, surfaceAttrs);
            if (next == EGL_NO_SURFACE) {
                logEgl("eglCreateWindowSurface");
                ANativeWindow_release(window);
                return false;
            }
            window_ = window;
            generation_ = generation;
            surface_ = next;
            if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
                logEgl("eglMakeCurrent");
                detachSurface();
                return false;
            }
            // FramePacer in un1box_jni.cpp schedules posts just after display vsync.
            // A blocking EGL swap interval here would wait for a second vsync.
            eglSwapInterval(display_, 0);
            EGLint sw = 0, sh = 0;
            if (eglQuerySurface(display_, surface_, EGL_WIDTH, &sw) != EGL_TRUE ||
                eglQuerySurface(display_, surface_, EGL_HEIGHT, &sh) != EGL_TRUE ||
                sw <= 0 || sh <= 0) {
                detachSurface();
                return false;
            }
            surfaceWidth_ = sw;
            surfaceHeight_ = sh;
            if (!initializeGl()) {
                detachSurface();
                return false;
            }
            const char *vendor = reinterpret_cast<const char *>(glGetString(GL_VENDOR));
            const char *renderer = reinterpret_cast<const char *>(glGetString(GL_RENDERER));
            const char *version = reinterpret_cast<const char *>(glGetString(GL_VERSION));
            __android_log_print(ANDROID_LOG_INFO, "Un1boxGPU",
                "EGL presenter active: vendor=%s renderer=%s version=%s surface=%dx%d",
                vendor ? vendor : "?", renderer ? renderer : "?",
                version ? version : "?", surfaceWidth_, surfaceHeight_);
        } else if (eglMakeCurrent(display_, surface_, surface_, context_) != EGL_TRUE) {
            recoverEglFailure("eglMakeCurrent frame");
            return false;
        }

        if (stride == width * 4) {
            upload_ = pixels;
        } else {
            packed_.resize(static_cast<size_t>(width) * height * 4);
            for (uint32_t y = 0; y < height; ++y)
                std::memcpy(packed_.data() + static_cast<size_t>(y) * width * 4,
                            pixels + static_cast<size_t>(y) * stride,
                            static_cast<size_t>(width) * 4);
            upload_ = packed_.data();
        }

        // Rotate through three textures. This avoids overwriting the texture the GPU
        // may still be sampling from the previous frame.
        textureIndex_ = (textureIndex_ + 1) % kTextureCount;
        GLuint texture = textures_[textureIndex_];
        glBindTexture(GL_TEXTURE_2D, texture);
        const GLint filter = nearest ? GL_NEAREST : GL_LINEAR;
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        if (textureWidths_[textureIndex_] != static_cast<GLsizei>(width) ||
            textureHeights_[textureIndex_] != static_cast<GLsizei>(height)) {
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, static_cast<GLsizei>(width),
                         static_cast<GLsizei>(height), 0, GL_RGBA, GL_UNSIGNED_BYTE, upload_);
            textureWidths_[textureIndex_] = static_cast<GLsizei>(width);
            textureHeights_[textureIndex_] = static_cast<GLsizei>(height);
        } else {
            glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, static_cast<GLsizei>(width),
                            static_cast<GLsizei>(height), GL_RGBA, GL_UNSIGNED_BYTE, upload_);
        }
        if (glGetError() != GL_NO_ERROR) {
            __android_log_print(ANDROID_LOG_WARN, "Un1boxGPU", "Texture upload failed; using CPU presenter");
            detachSurface();
            return false;
        }

        const float fit = std::min(static_cast<float>(surfaceWidth_) / width,
                                   static_cast<float>(surfaceHeight_) / height);
        const int vw = std::max(1, static_cast<int>(width * fit + 0.5f));
        const int vh = std::max(1, static_cast<int>(height * fit + 0.5f));
        const int vx = (surfaceWidth_ - vw) / 2;
        const int vy = (surfaceHeight_ - vh) / 2;
        glViewport(0, 0, surfaceWidth_, surfaceHeight_);
        glClearColor(0.f, 0.f, 0.f, 1.f);
        glClear(GL_COLOR_BUFFER_BIT);
        glViewport(vx, vy, vw, vh);
        glUseProgram(program_);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, texture);
        glUniform1i(textureUniform_, 0);
        glEnableVertexAttribArray(positionAttr_);
        glEnableVertexAttribArray(texcoordAttr_);
        glVertexAttribPointer(positionAttr_, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), vertices_);
        glVertexAttribPointer(texcoordAttr_, 2, GL_FLOAT, GL_FALSE, 4 * sizeof(GLfloat), vertices_ + 2);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray(positionAttr_);
        glDisableVertexAttribArray(texcoordAttr_);
        if (glGetError() != GL_NO_ERROR) {
            __android_log_print(ANDROID_LOG_WARN, "Un1boxGPU", "GLES draw failed; using CPU presenter");
            detachSurface();
            return false;
        }
        outWidth = surfaceWidth_;
        outHeight = surfaceHeight_;
        return true;
    }

    bool swapBuffers() {
        if (display_ == EGL_NO_DISPLAY || surface_ == EGL_NO_SURFACE) return false;
        if (eglSwapBuffers(display_, surface_) == EGL_TRUE) return true;
        recoverEglFailure("eglSwapBuffers");
        return false;
    }

    void detachSurface() {
        if (display_ != EGL_NO_DISPLAY && surface_ != EGL_NO_SURFACE &&
            context_ != EGL_NO_CONTEXT &&
            eglMakeCurrent(display_, surface_, surface_, context_) == EGL_TRUE) {
            glDeleteTextures(static_cast<GLsizei>(kTextureCount), textures_);
            if (program_) glDeleteProgram(program_);
        }
        std::fill(std::begin(textures_), std::end(textures_), 0);
        std::fill(std::begin(textureWidths_), std::end(textureWidths_), 0);
        std::fill(std::begin(textureHeights_), std::end(textureHeights_), 0);
        textureIndex_ = 0;
        program_ = 0;
        if (display_ != EGL_NO_DISPLAY) {
            eglMakeCurrent(display_, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
            if (surface_ != EGL_NO_SURFACE) eglDestroySurface(display_, surface_);
        }
        surface_ = EGL_NO_SURFACE;
        if (window_) ANativeWindow_release(window_);
        window_ = nullptr;
        generation_ = 0;
        surfaceWidth_ = surfaceHeight_ = 0;
        positionAttr_ = texcoordAttr_ = textureUniform_ = -1;
    }

    void shutdown() {
        detachSurface();
        if (display_ != EGL_NO_DISPLAY) {
            if (context_ != EGL_NO_CONTEXT) eglDestroyContext(display_, context_);
            eglTerminate(display_);
        }
        display_ = EGL_NO_DISPLAY;
        context_ = EGL_NO_CONTEXT;
        config_ = nullptr;
    }

private:
    static constexpr GLfloat vertices_[16] = {
        -1.f, -1.f, 0.f, 1.f,
         1.f, -1.f, 1.f, 1.f,
        -1.f,  1.f, 0.f, 0.f,
         1.f,  1.f, 1.f, 0.f
    };
    EGLDisplay display_ = EGL_NO_DISPLAY;
    EGLConfig config_ = nullptr;
    EGLContext context_ = EGL_NO_CONTEXT;
    EGLSurface surface_ = EGL_NO_SURFACE;
    ANativeWindow *window_ = nullptr;
    uint64_t generation_ = 0;
    int surfaceWidth_ = 0, surfaceHeight_ = 0;
    static constexpr size_t kTextureCount = 3;
    GLuint textures_[kTextureCount]{};
    GLsizei textureWidths_[kTextureCount]{}, textureHeights_[kTextureCount]{};
    size_t textureIndex_ = 0;
    GLuint program_ = 0;
    GLint positionAttr_ = -1, texcoordAttr_ = -1, textureUniform_ = -1;
    const uint8_t *upload_ = nullptr;
    std::vector<uint8_t> packed_;

    static void logEglError(const char *where, EGLint error) {
        __android_log_print(ANDROID_LOG_WARN, "Un1boxGPU", "%s failed: EGL error=0x%x",
                            where, error);
    }
    static void logEgl(const char *where) { logEglError(where, eglGetError()); }
    void recoverEglFailure(const char *where) {
        const EGLint error = eglGetError();
        logEglError(where, error);
        if (error == EGL_CONTEXT_LOST) shutdown();
        else detachSurface();
    }

    bool initializeDisplay() {
        if (display_ != EGL_NO_DISPLAY && context_ != EGL_NO_CONTEXT) return true;
        display_ = eglGetDisplay(EGL_DEFAULT_DISPLAY);
        if (display_ == EGL_NO_DISPLAY || eglInitialize(display_, nullptr, nullptr) != EGL_TRUE) {
            logEgl("eglInitialize");
            if (display_ != EGL_NO_DISPLAY) eglTerminate(display_);
            display_ = EGL_NO_DISPLAY;
            return false;
        }
        const EGLint attrs[] = {
            EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RENDERABLE_TYPE, EGL_OPENGL_ES2_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8,
            EGL_NATIVE_VISUAL_ID, WINDOW_FORMAT_RGBA_8888,
            EGL_NONE
        };
        EGLint count = 0;
        if (eglChooseConfig(display_, attrs, &config_, 1, &count) != EGL_TRUE || count < 1) {
            logEgl("eglChooseConfig");
            shutdown();
            return false;
        }
        const EGLint contextAttrs[] = { EGL_CONTEXT_CLIENT_VERSION, 2, EGL_NONE };
        context_ = eglCreateContext(display_, config_, EGL_NO_CONTEXT, contextAttrs);
        if (context_ == EGL_NO_CONTEXT) {
            logEgl("eglCreateContext");
            shutdown();
            return false;
        }
        return true;
    }

    static GLuint compileShader(GLenum type, const char *source) {
        GLuint shader = glCreateShader(type);
        glShaderSource(shader, 1, &source, nullptr);
        glCompileShader(shader);
        GLint ok = GL_FALSE;
        glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
        if (ok == GL_TRUE) return shader;
        GLint length = 0;
        glGetShaderiv(shader, GL_INFO_LOG_LENGTH, &length);
        std::string message(static_cast<size_t>(std::max(length, 1)), '\0');
        glGetShaderInfoLog(shader, length, nullptr, message.data());
        __android_log_print(ANDROID_LOG_ERROR, "Un1boxGPU", "Shader compile failed: %s", message.c_str());
        glDeleteShader(shader);
        return 0;
    }

    bool initializeGl() {
        static const char *vertex =
            "attribute vec2 aPosition; attribute vec2 aTexCoord; varying vec2 vTexCoord;"
            "void main(){ gl_Position=vec4(aPosition,0.0,1.0); vTexCoord=aTexCoord; }";
        static const char *fragment =
            "precision mediump float; varying vec2 vTexCoord; uniform sampler2D uTexture;"
            "void main(){ vec4 c=texture2D(uTexture,vTexCoord); gl_FragColor=vec4(c.bgr,1.0); }";
        GLuint vs = compileShader(GL_VERTEX_SHADER, vertex);
        GLuint fs = compileShader(GL_FRAGMENT_SHADER, fragment);
        if (!vs || !fs) {
            if (vs) glDeleteShader(vs);
            if (fs) glDeleteShader(fs);
            return false;
        }
        program_ = glCreateProgram();
        glAttachShader(program_, vs);
        glAttachShader(program_, fs);
        glBindAttribLocation(program_, 0, "aPosition");
        glBindAttribLocation(program_, 1, "aTexCoord");
        glLinkProgram(program_);
        glDeleteShader(vs);
        glDeleteShader(fs);
        GLint linked = GL_FALSE;
        glGetProgramiv(program_, GL_LINK_STATUS, &linked);
        if (linked != GL_TRUE) {
            GLint length = 0;
            glGetProgramiv(program_, GL_INFO_LOG_LENGTH, &length);
            std::string message(static_cast<size_t>(std::max(length, 1)), '\0');
            glGetProgramInfoLog(program_, length, nullptr, message.data());
            __android_log_print(ANDROID_LOG_ERROR, "Un1boxGPU", "Program link failed: %s", message.c_str());
            glDeleteProgram(program_);
            program_ = 0;
            return false;
        }
        positionAttr_ = glGetAttribLocation(program_, "aPosition");
        texcoordAttr_ = glGetAttribLocation(program_, "aTexCoord");
        textureUniform_ = glGetUniformLocation(program_, "uTexture");
        glGenTextures(static_cast<GLsizei>(kTextureCount), textures_);
        for (GLuint texture : textures_) {
            if (!texture) return false;
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        }
        return positionAttr_ >= 0 && texcoordAttr_ >= 0 && textureUniform_ >= 0;
    }
};
