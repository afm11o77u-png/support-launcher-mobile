#pragma once

#include "util/gpu_device.h"

#include <android/native_window.h>
#include <atomic>
#include <deque>
#include <mutex>
#include <vector>

class AndroidSoftwareTexture;

class AndroidSoftwareGPUDevice final : public GPUDevice
{
public:
  AndroidSoftwareGPUDevice();
  ~AndroidSoftwareGPUDevice() override;

  void SetWindow(ANativeWindow* window);
  float GetActualFps() const { return _actualFps.load(std::memory_order_relaxed); }

  RenderAPI GetRenderAPI() const override;
  bool HasSurface() const override;
  void DestroySurface() override;
  bool UpdateWindow() override;
  void ResizeWindow(s32 new_window_width, s32 new_window_height, float new_window_scale) override;
  std::string GetDriverInfo() const override;
  void ExecuteAndWaitForGPUIdle() override;

  std::unique_ptr<GPUTexture> CreateTexture(u32 width, u32 height, u32 layers, u32 levels, u32 samples,
                                            GPUTexture::Type type, GPUTexture::Format format,
                                            const void* data = nullptr, u32 data_stride = 0) override;
  std::unique_ptr<GPUSampler> CreateSampler(const GPUSampler::Config& config) override;
  std::unique_ptr<GPUTextureBuffer> CreateTextureBuffer(GPUTextureBuffer::Format format,
                                                        u32 size_in_elements) override;
  std::unique_ptr<GPUDownloadTexture> CreateDownloadTexture(u32 width, u32 height,
                                                            GPUTexture::Format format) override;
  std::unique_ptr<GPUDownloadTexture> CreateDownloadTexture(u32 width, u32 height, GPUTexture::Format format,
                                                            void* memory, size_t memory_size,
                                                            u32 memory_stride) override;

  void CopyTextureRegion(GPUTexture* dst, u32 dst_x, u32 dst_y, u32 dst_layer, u32 dst_level, GPUTexture* src,
                         u32 src_x, u32 src_y, u32 src_layer, u32 src_level, u32 width, u32 height) override;
  void ResolveTextureRegion(GPUTexture* dst, u32 dst_x, u32 dst_y, u32 dst_layer, u32 dst_level, GPUTexture* src,
                            u32 src_x, u32 src_y, u32 width, u32 height) override;

  std::unique_ptr<GPUPipeline> CreatePipeline(const GPUPipeline::GraphicsConfig& config,
                                              Error* error = nullptr) override;

  void PushDebugGroup(const char* name) override;
  void PopDebugGroup() override;
  void InsertDebugMessage(const char* msg) override;

  void MapVertexBuffer(u32 vertex_size, u32 vertex_count, void** map_ptr, u32* map_space,
                       u32* map_base_vertex) override;
  void UnmapVertexBuffer(u32 vertex_size, u32 vertex_count) override;
  void MapIndexBuffer(u32 index_count, DrawIndex** map_ptr, u32* map_space, u32* map_base_index) override;
  void UnmapIndexBuffer(u32 used_size) override;

  void PushUniformBuffer(const void* data, u32 data_size) override;
  void* MapUniformBuffer(u32 size) override;
  void UnmapUniformBuffer(u32 size) override;

  void SetRenderTargets(GPUTexture* const* rts, u32 num_rts, GPUTexture* ds,
                        GPUPipeline::RenderPassFlag flags = GPUPipeline::NoRenderPassFlags) override;
  void SetPipeline(GPUPipeline* pipeline) override;
  void SetTextureSampler(u32 slot, GPUTexture* texture, GPUSampler* sampler) override;
  void SetTextureBuffer(u32 slot, GPUTextureBuffer* buffer) override;
  void SetViewport(const GSVector4i rc) override;
  void SetScissor(const GSVector4i rc) override;

  void Draw(u32 vertex_count, u32 base_vertex) override;
  void DrawIndexed(u32 index_count, u32 base_index, u32 base_vertex) override;
  void DrawIndexedWithBarrier(u32 index_count, u32 base_index, u32 base_vertex, DrawBarrier type) override;

  bool BeginPresent(bool skip_present, u32 clear_color = DEFAULT_CLEAR_COLOR) override;
  void EndPresent(bool explicit_submit) override;
  void SubmitPresent() override;

  void SetVSyncMode(GPUVSyncMode mode, bool allow_present_throttle) override;
  bool SupportsTextureFormat(GPUTexture::Format format) const override;

protected:
  bool CreateDevice(std::string_view adapter, bool threaded_presentation,
                    std::optional<bool> exclusive_fullscreen_control, FeatureMask disabled_features,
                    Error* error) override;
  void DestroyDevice() override;

  std::unique_ptr<GPUShader> CreateShaderFromBinary(GPUShaderStage stage, std::span<const u8> data,
                                                    Error* error) override;
  std::unique_ptr<GPUShader> CreateShaderFromSource(GPUShaderStage stage, GPUShaderLanguage language,
                                                    std::string_view source, const char* entry_point,
                                                    DynamicHeapArray<u8>* out_binary, Error* error) override;

private:
  void BlitTextureLocked(const AndroidSoftwareTexture* tex, u32 view_x, u32 view_y, u32 view_w, u32 view_h);
  void RecordFrameTimestamp();

  std::mutex _windowMutex;
  ANativeWindow* _window = nullptr;
  u32 _bufferWidth = 0;
  u32 _bufferHeight = 0;

  AndroidSoftwareTexture* _boundTexture = nullptr;
  float _srcRect[4] = {0.0f, 0.0f, 1.0f, 1.0f};
  bool _hasSrcRect = false;
  bool _inPresent = false;
  bool _firstFrameLogged = false;

  std::vector<u8> _uniformStaging;
  std::vector<u8> _vertexStaging;
  std::vector<DrawIndex> _indexStaging;

  std::mutex _fpsMutex;
  std::deque<int64_t> _frameTimestampsNs;
  std::atomic<float> _actualFps{0.0f};
};
