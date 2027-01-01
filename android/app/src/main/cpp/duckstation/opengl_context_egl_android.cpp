#include "opengl_context_egl_android.h"

#include "common/error.h"
#include "common/log.h"

#include <android/native_window.h>

Log_SetChannel(ContextEGLAndroid);

ContextEGLAndroid::ContextEGLAndroid(const WindowInfo& wi) : OpenGLContextEGL(wi)
{
}

ContextEGLAndroid::~ContextEGLAndroid() = default;

std::unique_ptr<OpenGLContext> ContextEGLAndroid::Create(const WindowInfo& wi,
                                                         std::span<const Version> versions_to_try, Error* error)
{
  std::unique_ptr<ContextEGLAndroid> context = std::make_unique<ContextEGLAndroid>(wi);
  if (!context->Initialize(versions_to_try, error))
    return nullptr;

  return context;
}

std::unique_ptr<OpenGLContext> ContextEGLAndroid::CreateSharedContext(const WindowInfo& wi, Error* error)
{
  std::unique_ptr<ContextEGLAndroid> context = std::make_unique<ContextEGLAndroid>(wi);
  context->m_display = m_display;

  if (!context->CreateContextAndSurface(m_version, m_context, false))
  {
    Error::SetStringView(error, "Failed to create shared Android EGL context/surface");
    return nullptr;
  }

  return context;
}

EGLDisplay ContextEGLAndroid::GetPlatformDisplay(Error* error)
{
  return GetFallbackDisplay(error);
}

EGLSurface ContextEGLAndroid::CreatePlatformSurface(EGLConfig config, void* win, Error* error)
{
  ANativeWindow* window = static_cast<ANativeWindow*>(win);
  if (window)
  {
    EGLint format = 0;
    if (eglGetConfigAttrib(m_display, config, EGL_NATIVE_VISUAL_ID, &format) && format != 0)
    {
      ANativeWindow_setBuffersGeometry(window, 0, 0, format);
    }
  }
  return CreateFallbackSurface(config, win, error);
}
