#include "AndroidSoftwareGPUDevice.h"

#include "common/log.h"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>

Log_SetChannel(AndroidSoftwareGPU);

class AndroidSoftwareTexture final : public GPUTexture
{
public:
  AndroidSoftwareTexture(u16 width, u16 height, u8 layers, u8 levels, u8 samples, Type type, Format format,
                         const void* data, u32 data_stride)
    : GPUTexture(width, height, layers, levels, samples, type, format)
  {
    const size_t pitch = static_cast<size_t>(width) * 4u;
    _pixels.resize(pitch * static_cast<size_t>(height), 0u);
    if (data)
    {
      const u32 copy_stride = (data_stride > 0) ? data_stride : static_cast<u32>(pitch);
      const u8* src = static_cast<const u8*>(data);
      for (u32 y = 0; y < height; ++y)
      {
        std::memcpy(_pixels.data() + y * width, src + static_cast<size_t>(y) * copy_stride, pitch);
      }
    }
  }

  ~AndroidSoftwareTexture() override = default;

  bool Update(u32 x, u32 y, u32 width, u32 height, const void* data, u32 pitch, u32 layer, u32 level) override
  {
    (void)layer;
    (void)level;
    if (!data || x + width > m_width || y + height > m_height)
      return false;

    const u8* src = static_cast<const u8*>(data);
    for (u32 row = 0; row < height; ++row)
    {
      std::memcpy(_pixels.data() + (static_cast<size_t>(y + row) * m_width + x),
                  src + static_cast<size_t>(row) * pitch,
                  static_cast<size_t>(width) * 4u);
    }
    return true;
  }

  bool Map(void** map, u32* map_stride, u32 x, u32 y, u32 width, u32 height, u32 layer, u32 level) override
  {
    (void)width;
    (void)height;
    (void)layer;
    (void)level;
    if (!map || !map_stride || x >= m_width || y >= m_height)
      return false;
    *map = _pixels.data() + static_cast<size_t>(y) * m_width + x;
    *map_stride = static_cast<u32>(m_width) * 4u;
    return true;
  }

  void Unmap() override {}
  void SetDebugName(std::string_view name) override { (void)name; }

  const u32* GetPixels() const { return _pixels.data(); }

private:
  std::vector<u32> _pixels;
};

namespace {
class DummySampler final : public GPUSampler
{
public:
  void SetDebugName(std::string_view name) override { (void)name; }
};

class DummyTextureBuffer final : public GPUTextureBuffer
{
public:
  DummyTextureBuffer(Format format, u32 size_in_elements) : GPUTextureBuffer(format, size_in_elements) {}
  void* Map(u32 required_elements) override
  {
    _buf.resize(static_cast<size_t>(required_elements) * 16u);
    return _buf.data();
  }
  void Unmap(u32 used_elements) override { (void)used_elements; }
  void SetDebugName(std::string_view name) override { (void)name; }

private:
  std::vector<u8> _buf;
};

class DummyDownloadTexture final : public GPUDownloadTexture
{
public:
  DummyDownloadTexture(u32 width, u32 height, GPUTexture::Format format)
    : GPUDownloadTexture(width, height, format, false)
  {
    _mem.resize(static_cast<size_t>(width) * height * 4u);
    m_map_pointer = _mem.data();
    m_current_pitch = width * 4u;
  }
  void CopyFromTexture(u32 dst_x, u32 dst_y, GPUTexture* src, u32 src_x, u32 src_y, u32 width, u32 height,
                       u32 src_layer, u32 src_level, bool use_transfer_pitch) override
  {
    (void)dst_x; (void)dst_y; (void)src; (void)src_x; (void)src_y;
    (void)width; (void)height; (void)src_layer; (void)src_level; (void)use_transfer_pitch;
  }
  bool Map(u32 x, u32 y, u32 width, u32 height) override
  {
    (void)x; (void)y; (void)width; (void)height;
    return true;
  }
  void Unmap() override {}
  void Flush() override {}
  void SetDebugName(std::string_view name) override { (void)name; }

private:
  std::vector<u8> _mem;
};

class DummyShader final : public GPUShader
{
public:
  explicit DummyShader(GPUShaderStage stage) : GPUShader(stage) {}
  void SetDebugName(std::string_view name) override { (void)name; }
};

class DummyPipeline final : public GPUPipeline
{
public:
  void SetDebugName(std::string_view name) override { (void)name; }
};
} // namespace

AndroidSoftwareGPUDevice::AndroidSoftwareGPUDevice() = default;

AndroidSoftwareGPUDevice::~AndroidSoftwareGPUDevice()
{
  SetWindow(nullptr);
}

void AndroidSoftwareGPUDevice::SetWindow(ANativeWindow* window)
{
  std::lock_guard<std::mutex> lock(_windowMutex);
  if (_window != window)
  {
    if (_window != nullptr)
    {
      ANativeWindow_release(_window);
      _window = nullptr;
    }
    if (window != nullptr)
    {
      ANativeWindow_acquire(window);
      _window = window;
    }
  }
  _bufferWidth = 0;
  _bufferHeight = 0;
}

RenderAPI AndroidSoftwareGPUDevice::GetRenderAPI() const
{
  return RenderAPI::None;
}

bool AndroidSoftwareGPUDevice::HasSurface() const
{
  return true;
}

void AndroidSoftwareGPUDevice::DestroySurface()
{
}

bool AndroidSoftwareGPUDevice::UpdateWindow()
{
  return true;
}

void AndroidSoftwareGPUDevice::ResizeWindow(s32 new_window_width, s32 new_window_height, float new_window_scale)
{
  m_window_info.surface_width = static_cast<u32>(std::max(1, new_window_width));
  m_window_info.surface_height = static_cast<u32>(std::max(1, new_window_height));
  m_window_info.surface_scale = new_window_scale;
}

std::string AndroidSoftwareGPUDevice::GetDriverInfo() const
{
  return "Android Software ANativeWindow";
}

void AndroidSoftwareGPUDevice::ExecuteAndWaitForGPUIdle()
{
}

std::unique_ptr<GPUTexture> AndroidSoftwareGPUDevice::CreateTexture(u32 width, u32 height, u32 layers, u32 levels,
                                                                    u32 samples, GPUTexture::Type type,
                                                                    GPUTexture::Format format, const void* data,
                                                                    u32 data_stride)
{
  return std::make_unique<AndroidSoftwareTexture>(
    static_cast<u16>(width), static_cast<u16>(height), static_cast<u8>(layers), static_cast<u8>(levels),
    static_cast<u8>(samples), type, format, data, data_stride);
}

std::unique_ptr<GPUSampler> AndroidSoftwareGPUDevice::CreateSampler(const GPUSampler::Config& config)
{
  (void)config;
  return std::make_unique<DummySampler>();
}

std::unique_ptr<GPUTextureBuffer> AndroidSoftwareGPUDevice::CreateTextureBuffer(GPUTextureBuffer::Format format,
                                                                                u32 size_in_elements)
{
  return std::make_unique<DummyTextureBuffer>(format, size_in_elements);
}

std::unique_ptr<GPUDownloadTexture> AndroidSoftwareGPUDevice::CreateDownloadTexture(u32 width, u32 height,
                                                                                    GPUTexture::Format format)
{
  return std::make_unique<DummyDownloadTexture>(width, height, format);
}

std::unique_ptr<GPUDownloadTexture> AndroidSoftwareGPUDevice::CreateDownloadTexture(u32 width, u32 height,
                                                                                    GPUTexture::Format format,
                                                                                    void* memory, size_t memory_size,
                                                                                    u32 memory_stride)
{
  (void)memory; (void)memory_size; (void)memory_stride;
  return std::make_unique<DummyDownloadTexture>(width, height, format);
}

void AndroidSoftwareGPUDevice::CopyTextureRegion(GPUTexture* dst, u32 dst_x, u32 dst_y, u32 dst_layer, u32 dst_level,
                                                 GPUTexture* src, u32 src_x, u32 src_y, u32 src_layer, u32 src_level,
                                                 u32 width, u32 height)
{
  (void)dst; (void)dst_x; (void)dst_y; (void)dst_layer; (void)dst_level;
  (void)src; (void)src_x; (void)src_y; (void)src_layer; (void)src_level;
  (void)width; (void)height;
}

void AndroidSoftwareGPUDevice::ResolveTextureRegion(GPUTexture* dst, u32 dst_x, u32 dst_y, u32 dst_layer, u32 dst_level,
                                                    GPUTexture* src, u32 src_x, u32 src_y, u32 width, u32 height)
{
  (void)dst; (void)dst_x; (void)dst_y; (void)dst_layer; (void)dst_level;
  (void)src; (void)src_x; (void)src_y; (void)width; (void)height;
}

std::unique_ptr<GPUPipeline> AndroidSoftwareGPUDevice::CreatePipeline(const GPUPipeline::GraphicsConfig& config,
                                                                      Error* error)
{
  (void)config;
  (void)error;
  return std::make_unique<DummyPipeline>();
}

void AndroidSoftwareGPUDevice::PushDebugGroup(const char* name) { (void)name; }
void AndroidSoftwareGPUDevice::PopDebugGroup() {}
void AndroidSoftwareGPUDevice::InsertDebugMessage(const char* msg) { (void)msg; }

void AndroidSoftwareGPUDevice::MapVertexBuffer(u32 vertex_size, u32 vertex_count, void** map_ptr, u32* map_space,
                                               u32* map_base_vertex)
{
  const size_t bytes = static_cast<size_t>(vertex_size) * vertex_count;
  _vertexStaging.resize(std::max<size_t>(bytes, 64u));
  *map_ptr = _vertexStaging.data();
  *map_space = vertex_count;
  *map_base_vertex = 0;
}

void AndroidSoftwareGPUDevice::UnmapVertexBuffer(u32 vertex_size, u32 vertex_count)
{
  (void)vertex_size; (void)vertex_count;
}

void AndroidSoftwareGPUDevice::MapIndexBuffer(u32 index_count, DrawIndex** map_ptr, u32* map_space, u32* map_base_index)
{
  _indexStaging.resize(std::max<size_t>(index_count, 64u));
  *map_ptr = _indexStaging.data();
  *map_space = index_count;
  *map_base_index = 0;
}

void AndroidSoftwareGPUDevice::UnmapIndexBuffer(u32 used_size) { (void)used_size; }

void AndroidSoftwareGPUDevice::PushUniformBuffer(const void* data, u32 data_size)
{
  // GPU::PresentDisplay() passes Uniforms { float src_rect[4]; ... }
  if (_inPresent && data && data_size >= sizeof(float) * 4)
  {
    std::memcpy(_srcRect, data, sizeof(_srcRect));
    _hasSrcRect = true;
  }
}

void* AndroidSoftwareGPUDevice::MapUniformBuffer(u32 size)
{
  _uniformStaging.resize(std::max<size_t>(size, 64u));
  return _uniformStaging.data();
}

void AndroidSoftwareGPUDevice::UnmapUniformBuffer(u32 size)
{
  if (_inPresent && size >= sizeof(float) * 4 && _uniformStaging.size() >= sizeof(float) * 4)
  {
    std::memcpy(_srcRect, _uniformStaging.data(), sizeof(_srcRect));
    _hasSrcRect = true;
  }
}

void AndroidSoftwareGPUDevice::SetRenderTargets(GPUTexture* const* rts, u32 num_rts, GPUTexture* ds,
                                                GPUPipeline::RenderPassFlag flags)
{
  (void)rts; (void)num_rts; (void)ds; (void)flags;
}

void AndroidSoftwareGPUDevice::SetPipeline(GPUPipeline* pipeline) { (void)pipeline; }

void AndroidSoftwareGPUDevice::SetTextureSampler(u32 slot, GPUTexture* texture, GPUSampler* sampler)
{
  (void)sampler;
  if (slot == 0)
  {
    _boundTexture = static_cast<AndroidSoftwareTexture*>(texture);
  }
}

void AndroidSoftwareGPUDevice::SetTextureBuffer(u32 slot, GPUTextureBuffer* buffer)
{
  (void)slot; (void)buffer;
}

void AndroidSoftwareGPUDevice::SetViewport(const GSVector4i rc) { (void)rc; }
void AndroidSoftwareGPUDevice::SetScissor(const GSVector4i rc) { (void)rc; }
void AndroidSoftwareGPUDevice::Draw(u32 vertex_count, u32 base_vertex) { (void)vertex_count; (void)base_vertex; }
void AndroidSoftwareGPUDevice::DrawIndexed(u32 index_count, u32 base_index, u32 base_vertex)
{
  (void)index_count; (void)base_index; (void)base_vertex;
}
void AndroidSoftwareGPUDevice::DrawIndexedWithBarrier(u32 index_count, u32 base_index, u32 base_vertex, DrawBarrier type)
{
  (void)index_count; (void)base_index; (void)base_vertex; (void)type;
}

bool AndroidSoftwareGPUDevice::BeginPresent(bool skip_present, u32 clear_color)
{
  (void)clear_color;
  _inPresent = !skip_present;
  _boundTexture = nullptr;
  _hasSrcRect = false;
  return !skip_present;
}

void AndroidSoftwareGPUDevice::EndPresent(bool explicit_submit)
{
  (void)explicit_submit;
  if (!_inPresent)
    return;
  _inPresent = false;

  RecordFrameTimestamp();

  if (!_boundTexture || _boundTexture->GetWidth() == 0 || _boundTexture->GetHeight() == 0)
    return;

  const u32 texW = _boundTexture->GetWidth();
  const u32 texH = _boundTexture->GetHeight();
  u32 viewX = 0;
  u32 viewY = 0;
  u32 viewW = texW;
  u32 viewH = texH;

  if (_hasSrcRect)
  {
    const int rx = static_cast<int>(std::lround(_srcRect[0] * static_cast<float>(texW)));
    const int ry = static_cast<int>(std::lround(_srcRect[1] * static_cast<float>(texH)));
    const int rw = static_cast<int>(std::lround(_srcRect[2] * static_cast<float>(texW)));
    const int rh = static_cast<int>(std::lround(_srcRect[3] * static_cast<float>(texH)));
    if (rw > 0 && rh > 0 && rx >= 0 && ry >= 0 &&
        static_cast<u32>(rx + rw) <= texW && static_cast<u32>(ry + rh) <= texH)
    {
      viewX = static_cast<u32>(rx);
      viewY = static_cast<u32>(ry);
      viewW = static_cast<u32>(rw);
      viewH = static_cast<u32>(rh);
    }
  }

  std::lock_guard<std::mutex> lock(_windowMutex);
  BlitTextureLocked(_boundTexture, viewX, viewY, viewW, viewH);
}

void AndroidSoftwareGPUDevice::SubmitPresent() {}

void AndroidSoftwareGPUDevice::SetVSyncMode(GPUVSyncMode mode, bool allow_present_throttle)
{
  (void)allow_present_throttle;
  m_vsync_mode = mode;
}

bool AndroidSoftwareGPUDevice::SupportsTextureFormat(GPUTexture::Format format) const
{
  // Force GPU_SW to convert both 15-bit and 24-bit PS1 framebuffers into RGBA8.
  return format == GPUTexture::Format::RGBA8;
}

bool AndroidSoftwareGPUDevice::CreateDevice(std::string_view adapter, bool threaded_presentation,
                                            std::optional<bool> exclusive_fullscreen_control,
                                            FeatureMask disabled_features, Error* error)
{
  (void)adapter;
  (void)threaded_presentation;
  (void)exclusive_fullscreen_control;
  (void)disabled_features;
  (void)error;
  m_max_texture_size = 4096;
  m_max_multisamples = 1;
  m_window_info.surface_width = 640;
  m_window_info.surface_height = 480;
  m_window_info.surface_scale = 1.0f;
  return true;
}

void AndroidSoftwareGPUDevice::DestroyDevice()
{
  std::lock_guard<std::mutex> lock(_windowMutex);
  _bufferWidth = 0;
  _bufferHeight = 0;
}

std::unique_ptr<GPUShader> AndroidSoftwareGPUDevice::CreateShaderFromBinary(GPUShaderStage stage,
                                                                            std::span<const u8> data, Error* error)
{
  (void)data; (void)error;
  return std::make_unique<DummyShader>(stage);
}

std::unique_ptr<GPUShader> AndroidSoftwareGPUDevice::CreateShaderFromSource(GPUShaderStage stage,
                                                                            GPUShaderLanguage language,
                                                                            std::string_view source,
                                                                            const char* entry_point,
                                                                            DynamicHeapArray<u8>* out_binary,
                                                                            Error* error)
{
  (void)language; (void)source; (void)entry_point; (void)out_binary; (void)error;
  return std::make_unique<DummyShader>(stage);
}

void AndroidSoftwareGPUDevice::BlitTextureLocked(const AndroidSoftwareTexture* tex, u32 view_x, u32 view_y,
                                                 u32 view_w, u32 view_h)
{
  if (_window == nullptr || tex == nullptr || view_w == 0 || view_h == 0)
    return;

  if (_bufferWidth != view_w || _bufferHeight != view_h)
  {
    const int32_t geomRet = ANativeWindow_setBuffersGeometry(
      _window, static_cast<int32_t>(view_w), static_cast<int32_t>(view_h), WINDOW_FORMAT_RGBA_8888);
    if (geomRet != 0)
      return;
    _bufferWidth = view_w;
    _bufferHeight = view_h;
  }

  ANativeWindow_Buffer outBuffer{};
  if (ANativeWindow_lock(_window, &outBuffer, nullptr) != 0 || outBuffer.bits == nullptr)
    return;

  if (outBuffer.width <= 0 || outBuffer.height <= 0 || outBuffer.stride <= 0)
  {
    ANativeWindow_unlockAndPost(_window);
    return;
  }

  const u32 texW = tex->GetWidth();
  const u32* srcPixels = tex->GetPixels();
  uint32_t* dstPixels = static_cast<uint32_t*>(outBuffer.bits);
  const u32 copyW = std::min<u32>(view_w, static_cast<u32>(std::min<int32_t>(outBuffer.width, outBuffer.stride)));
  const u32 copyH = std::min<u32>(view_h, static_cast<u32>(outBuffer.height));

  for (u32 y = 0; y < copyH; ++y)
  {
    const u32* srcRow = srcPixels + static_cast<size_t>(view_y + y) * texW + view_x;
    uint32_t* dstRow = dstPixels + static_cast<size_t>(y) * outBuffer.stride;
    for (u32 x = 0; x < copyW; ++x)
    {
      // Force alpha channel to 0xFF so frames are always opaque on SurfaceView.
      dstRow[x] = srcRow[x] | 0xFF000000u;
    }
  }

  ANativeWindow_unlockAndPost(_window);

  if (!_firstFrameLogged)
  {
    _firstFrameLogged = true;
    INFO_LOG("[BootStage] First frame presented ({}x{})", copyW, copyH);
  }
}

void AndroidSoftwareGPUDevice::RecordFrameTimestamp()
{
  const int64_t nowNs = std::chrono::duration_cast<std::chrono::nanoseconds>(
                          std::chrono::steady_clock::now().time_since_epoch())
                          .count();
  constexpr int64_t oneSecondNs = 1000000000LL;

  std::lock_guard<std::mutex> lock(_fpsMutex);
  _frameTimestampsNs.push_back(nowNs);
  while (!_frameTimestampsNs.empty() && (nowNs - _frameTimestampsNs.front()) > oneSecondNs)
  {
    _frameTimestampsNs.pop_front();
  }
  if (_frameTimestampsNs.size() >= 2)
  {
    const int64_t spanNs = _frameTimestampsNs.back() - _frameTimestampsNs.front();
    if (spanNs > 0)
    {
      const float fps = static_cast<float>(_frameTimestampsNs.size() - 1) * 1e9f / static_cast<float>(spanNs);
      _actualFps.store(fps, std::memory_order_relaxed);
    }
  }
}
