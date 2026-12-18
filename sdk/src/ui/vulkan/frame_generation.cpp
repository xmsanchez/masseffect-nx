#include "frame_generation.h"

#include <android/hardware_buffer.h>
#include <dlfcn.h>
#include <poll.h>
#include <unistd.h>

#include <atomic>
#include <cerrno>
#include <cstring>

#include <rex/cvar.h>
#include <rex/logging.h>
#include <rex/ui/vulkan/device.h>
#include <rex/ui/vulkan/instance.h>
#include <rex/ui/vulkan/presenter.h>
#include <rex/ui/vulkan/util.h>

#include "bb_lsfg.h"

REXCVAR_DEFINE_STRING(framegen_lsfg_dll, "", "UI/Vulkan",
                      "Android: frame generation (LSFG 3.1 through Bloodframe) with the shaders of this "
                      "Lossless.dll (the player's own copy of Lossless Scaling). Empty = off. Makes one frame "
                      "between every two real ones; use a FIFO swapchain so both are shown")
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);
REXCVAR_DEFINE_INT32(framegen_flow_scale, 100, "UI/Vulkan",
                     "Android frame generation: resolution of the motion estimation, in percent of the frame "
                     "(25-100; lower is faster and coarser)")
    .range(25, 100)
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);
REXCVAR_DEFINE_BOOL(framegen_performance, false, "UI/Vulkan",
                    "Android frame generation: the lighter LSFG model (performance mode)")
    .lifecycle(rex::cvar::Lifecycle::kInitOnly);

namespace {
std::atomic<uint64_t> g_generated_frames{0};
// Whether a frame generator is working (created and not failed), and the in-game menu's pause request.
std::atomic<bool> g_framegen_running{false};
std::atomic<bool> g_framegen_paused{false};

constexpr int32_t kSharedFormatRgba8 = 37;  // VK_FORMAT_R8G8B8A8_UNORM, Bloodframe's shared_format
constexpr uint64_t kFenceTimeoutNs = 1'000'000'000;
constexpr int kSyncFileTimeoutMs = 1000;
constexpr size_t kErrorLength = 512;

// Waits for a sync file (pollable: readable once signaled) and closes it. -1 is already complete.
bool WaitAndCloseSyncFile(int fd) {
  if (fd < 0) {
    return true;
  }
  pollfd poll_fd = {fd, POLLIN, 0};
  int result;
  do {
    result = poll(&poll_fd, 1, kSyncFileTimeoutMs);
  } while (result < 0 && errno == EINTR);
  close(fd);
  return result > 0;
}
}  // namespace

extern "C" uint64_t RexPerfGeneratedFrames(void) {
  return g_generated_frames.load(std::memory_order_relaxed);
}

// The in-game menu's frame generation switch (me_android_jni.cpp): paused, real frames are presented alone.
extern "C" void RexFrameGenerationSetPaused(int paused) {
  g_framegen_paused.store(paused != 0, std::memory_order_relaxed);
}

// 0 off (not started, unavailable or failed), 1 generating, 2 paused.
extern "C" int RexFrameGenerationState(void) {
  if (!g_framegen_running.load(std::memory_order_relaxed)) {
    return 0;
  }
  return g_framegen_paused.load(std::memory_order_relaxed) ? 2 : 1;
}

namespace rex::ui::vulkan {

// libbloodframe.so's C API (dlopened: the game links nothing of it) and the device functions the shared
// function table does not load.
struct FrameGenerator::Api {
  decltype(&bb_lsfg_init) init = nullptr;
  decltype(&bb_lsfg_create_context) create_context = nullptr;
  decltype(&bb_lsfg_present) present = nullptr;
  decltype(&bb_lsfg_wait) wait = nullptr;
  decltype(&bb_lsfg_destroy_context) destroy_context = nullptr;
  decltype(&bb_lsfg_shutdown) shutdown = nullptr;
  decltype(&bb_lsfg_shader_set) shader_set = nullptr;
  decltype(&bb_lsfg_diagnostics) diagnostics = nullptr;
  bool initialized = false;

  PFN_vkCmdBlitImage vkCmdBlitImage = nullptr;
  PFN_vkGetAndroidHardwareBufferPropertiesANDROID vkGetAndroidHardwareBufferPropertiesANDROID = nullptr;
};

void FrameGenerator::CountPresentedGeneratedFrame() {
  g_generated_frames.fetch_add(1, std::memory_order_relaxed);
}

bool FrameGenerator::Paused() {
  return g_framegen_paused.load(std::memory_order_relaxed);
}

std::unique_ptr<FrameGenerator> FrameGenerator::Create(const VulkanDevice* vulkan_device) {
  const std::string dll = REXCVAR_GET(framegen_lsfg_dll);
  if (dll.empty()) {
    return nullptr;
  }
  const VulkanDevice::Extensions& extensions = vulkan_device->extensions();
  if (vulkan_device->properties().apiVersion < VK_MAKE_API_VERSION(0, 1, 1, 0) ||
      !extensions.ext_ANDROID_external_memory_android_hardware_buffer ||
      !extensions.ext_EXT_queue_family_foreign) {
    REXLOG_WARN("[framegen] off: the Vulkan device has no AHardwareBuffer sharing (Vulkan 1.1 with "
                "VK_ANDROID_external_memory_android_hardware_buffer and VK_EXT_queue_family_foreign)");
    return nullptr;
  }
  if (access(dll.c_str(), R_OK) != 0) {
    REXLOG_WARN("[framegen] off: cannot read the Lossless.dll at {}", dll);
    return nullptr;
  }
  auto generator = std::unique_ptr<FrameGenerator>(new FrameGenerator(vulkan_device));
  if (!generator->Initialize()) {
    return nullptr;
  }
  g_framegen_paused.store(false, std::memory_order_relaxed);
  g_framegen_running.store(true, std::memory_order_relaxed);
  return generator;
}

FrameGenerator::FrameGenerator(const VulkanDevice* vulkan_device)
    : vulkan_device_(vulkan_device), api_(std::make_unique<Api>()) {}

bool FrameGenerator::Initialize() {
  // Left loaded for the life of the process: its runtime owns threads and a VkDevice.
  void* library = dlopen("libbloodframe.so", RTLD_NOW | RTLD_LOCAL);
  if (!library) {
    REXLOG_WARN("[framegen] off: libbloodframe.so is not in the package ({})", dlerror());
    return false;
  }
  Api& api = *api_;
  bool symbols_found = true;
  const auto symbol = [&](auto& function, const char* name) {
    function = reinterpret_cast<std::remove_reference_t<decltype(function)>>(dlsym(library, name));
    symbols_found &= function != nullptr;
  };
  symbol(api.init, "bb_lsfg_init");
  symbol(api.create_context, "bb_lsfg_create_context");
  symbol(api.present, "bb_lsfg_present");
  symbol(api.wait, "bb_lsfg_wait");
  symbol(api.destroy_context, "bb_lsfg_destroy_context");
  symbol(api.shutdown, "bb_lsfg_shutdown");
  symbol(api.shader_set, "bb_lsfg_shader_set");
  symbol(api.diagnostics, "bb_lsfg_diagnostics");
  if (!symbols_found) {
    REXLOG_WARN("[framegen] off: libbloodframe.so lacks part of the bb_lsfg API");
    return false;
  }

  const VulkanInstance* instance = vulkan_device_->vulkan_instance();
  const VulkanInstance::Functions& ifn = instance->functions();
  const VkDevice device = vulkan_device_->device();
  api.vkCmdBlitImage =
      reinterpret_cast<PFN_vkCmdBlitImage>(ifn.vkGetDeviceProcAddr(device, "vkCmdBlitImage"));
  api.vkGetAndroidHardwareBufferPropertiesANDROID =
      reinterpret_cast<PFN_vkGetAndroidHardwareBufferPropertiesANDROID>(
          ifn.vkGetDeviceProcAddr(device, "vkGetAndroidHardwareBufferPropertiesANDROID"));
  if (!api.vkCmdBlitImage || !api.vkGetAndroidHardwareBufferPropertiesANDROID ||
      !ifn.vkGetPhysicalDeviceProperties2) {
    REXLOG_WARN("[framegen] off: missing Vulkan entry points for AHardwareBuffer sharing");
    return false;
  }

  // Bloodframe makes its own device on the same GPU, through the same driver (a Turnip zip included).
  VkPhysicalDeviceIDProperties id_properties = {};
  id_properties.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_ID_PROPERTIES;
  VkPhysicalDeviceProperties2 properties2 = {};
  properties2.sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2;
  properties2.pNext = &id_properties;
  ifn.vkGetPhysicalDeviceProperties2(vulkan_device_->physical_device(), &properties2);

  const std::string dll = REXCVAR_GET(framegen_lsfg_dll);
  BbLsfgConfig config = {};
  config.vk_get_instance_proc_addr = reinterpret_cast<void*>(ifn.vkGetInstanceProcAddr);
  config.dll_path = dll.c_str();
  std::memcpy(config.device_uuid, id_properties.deviceUUID, sizeof(config.device_uuid));
  std::memcpy(config.driver_uuid, id_properties.driverUUID, sizeof(config.driver_uuid));
  config.flow_scale = float(REXCVAR_GET(framegen_flow_scale)) / 100.0f;
  config.performance = REXCVAR_GET(framegen_performance) ? 1 : 0;
  config.generation_count = 1;  // 2x: one frame between two real ones (30 -> 60 on a 60 Hz panel)
  config.shared_format = kSharedFormatRgba8;
  config.hdr = 0;
  config.fp16 = 1;  // the half-precision set when the dll and GPU have it, else full precision
  BbLsfgInfo info = {};
  char error[kErrorLength] = {};
  if (api.init(&config, &info, error, sizeof(error)) != 0) {
    REXLOG_ERROR("[framegen] off: Bloodframe did not start: {}", error);
    return false;
  }
  api.initialized = true;
  input_usage_ = info.input_ahb_usage;
  output_usage_ = info.output_ahb_usage;
  char shader_reason[kErrorLength] = {};
  const int shader_set = api.shader_set(shader_reason, sizeof(shader_reason));
  char diagnostics[kErrorLength] = {};
  api.diagnostics(diagnostics, sizeof(diagnostics));
  REXLOG_INFO("[framegen] LSFG 2x with {}: flow scale {} %, {} model, shader set {} ({}); {}", dll,
              REXCVAR_GET(framegen_flow_scale), config.performance ? "performance" : "quality", shader_set,
              shader_reason, diagnostics);

  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  VkCommandPoolCreateInfo pool_info = {};
  pool_info.sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO;
  pool_info.flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT;
  pool_info.queueFamilyIndex = vulkan_device_->queue_family_graphics_compute();
  VkCommandBufferAllocateInfo buffer_info = {};
  buffer_info.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO;
  buffer_info.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
  buffer_info.commandBufferCount = 1;
  VkFenceCreateInfo fence_info = {};
  fence_info.sType = VK_STRUCTURE_TYPE_FENCE_CREATE_INFO;
  if (dfn.vkCreateCommandPool(device, &pool_info, nullptr, &command_pool_) != VK_SUCCESS ||
      (buffer_info.commandPool = command_pool_,
       dfn.vkAllocateCommandBuffers(device, &buffer_info, &command_buffer_) != VK_SUCCESS) ||
      dfn.vkCreateFence(device, &fence_info, nullptr, &fence_) != VK_SUCCESS) {
    REXLOG_ERROR("[framegen] off: cannot create the copy command buffer");
    return false;
  }
  return true;
}

FrameGenerator::~FrameGenerator() {
  g_framegen_running.store(false, std::memory_order_relaxed);
  g_framegen_paused.store(false, std::memory_order_relaxed);
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const VkDevice device = vulkan_device_->device();
  // Every submission of ours was waited for (Submit); only Bloodframe's own work can still run.
  DestroyContext();
  if (api_->initialized) {
    api_->shutdown();
  }
  if (fence_ != VK_NULL_HANDLE) {
    dfn.vkDestroyFence(device, fence_, nullptr);
  }
  if (command_pool_ != VK_NULL_HANDLE) {
    dfn.vkDestroyCommandPool(device, command_pool_, nullptr);
  }
}

bool FrameGenerator::Fail(const std::string& message) {
  REXLOG_ERROR("[framegen] turned off for this session: {}", message);
  failed_ = true;
  g_framegen_running.store(false, std::memory_order_relaxed);
  return false;
}

bool FrameGenerator::CreateSharedImage(SharedImage& shared, uint64_t usage, VkExtent2D extent) {
  AHardwareBuffer_Desc desc = {};
  desc.width = extent.width;
  desc.height = extent.height;
  desc.layers = 1;
  desc.format = AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
  desc.usage = usage;
  if (AHardwareBuffer_allocate(&desc, &shared.buffer) != 0) {
    shared.buffer = nullptr;
    return false;
  }
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const VkDevice device = vulkan_device_->device();

  VkAndroidHardwareBufferFormatPropertiesANDROID format_properties = {};
  format_properties.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_FORMAT_PROPERTIES_ANDROID;
  VkAndroidHardwareBufferPropertiesANDROID buffer_properties = {};
  buffer_properties.sType = VK_STRUCTURE_TYPE_ANDROID_HARDWARE_BUFFER_PROPERTIES_ANDROID;
  buffer_properties.pNext = &format_properties;
  if (api_->vkGetAndroidHardwareBufferPropertiesANDROID(device, shared.buffer, &buffer_properties) !=
      VK_SUCCESS) {
    return false;
  }
  constexpr VkFormatFeatureFlags kBlitFeatures = VK_FORMAT_FEATURE_BLIT_SRC_BIT | VK_FORMAT_FEATURE_BLIT_DST_BIT;
  if ((format_properties.formatFeatures & kBlitFeatures) != kBlitFeatures) {
    REXLOG_ERROR("[framegen] the shared RGBA8 buffers cannot be blitted (format features {:#x})",
                 uint32_t(format_properties.formatFeatures));
    return false;
  }

  VkExternalMemoryImageCreateInfo external_info = {};
  external_info.sType = VK_STRUCTURE_TYPE_EXTERNAL_MEMORY_IMAGE_CREATE_INFO;
  external_info.handleTypes = VK_EXTERNAL_MEMORY_HANDLE_TYPE_ANDROID_HARDWARE_BUFFER_BIT_ANDROID;
  VkImageCreateInfo image_info = {};
  image_info.sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
  image_info.pNext = &external_info;
  image_info.imageType = VK_IMAGE_TYPE_2D;
  image_info.format = VK_FORMAT_R8G8B8A8_UNORM;
  image_info.extent = {extent.width, extent.height, 1};
  image_info.mipLevels = 1;
  image_info.arrayLayers = 1;
  image_info.samples = VK_SAMPLE_COUNT_1_BIT;
  image_info.tiling = VK_IMAGE_TILING_OPTIMAL;
  image_info.usage = VK_IMAGE_USAGE_TRANSFER_SRC_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
  image_info.sharingMode = VK_SHARING_MODE_EXCLUSIVE;
  image_info.initialLayout = VK_IMAGE_LAYOUT_UNDEFINED;
  if (dfn.vkCreateImage(device, &image_info, nullptr, &shared.image) != VK_SUCCESS) {
    shared.image = VK_NULL_HANDLE;
    return false;
  }

  VkImportAndroidHardwareBufferInfoANDROID import_info = {};
  import_info.sType = VK_STRUCTURE_TYPE_IMPORT_ANDROID_HARDWARE_BUFFER_INFO_ANDROID;
  import_info.buffer = shared.buffer;
  VkMemoryDedicatedAllocateInfo dedicated_info = {};
  dedicated_info.sType = VK_STRUCTURE_TYPE_MEMORY_DEDICATED_ALLOCATE_INFO;
  dedicated_info.pNext = &import_info;
  dedicated_info.image = shared.image;
  VkMemoryAllocateInfo allocate_info = {};
  allocate_info.sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO;
  allocate_info.pNext = &dedicated_info;
  allocate_info.allocationSize = buffer_properties.allocationSize;
  allocate_info.memoryTypeIndex = util::ChooseMemoryType(
      vulkan_device_->memory_types(), buffer_properties.memoryTypeBits, util::MemoryPurpose::kDeviceLocal);
  if (allocate_info.memoryTypeIndex == UINT32_MAX ||
      dfn.vkAllocateMemory(device, &allocate_info, nullptr, &shared.memory) != VK_SUCCESS) {
    shared.memory = VK_NULL_HANDLE;
    return false;
  }
  return dfn.vkBindImageMemory(device, shared.image, shared.memory, 0) == VK_SUCCESS;
}

void FrameGenerator::DestroySharedImage(SharedImage& shared) {
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const VkDevice device = vulkan_device_->device();
  if (shared.image != VK_NULL_HANDLE) {
    dfn.vkDestroyImage(device, shared.image, nullptr);
  }
  if (shared.memory != VK_NULL_HANDLE) {
    dfn.vkFreeMemory(device, shared.memory, nullptr);
  }
  if (shared.buffer) {
    AHardwareBuffer_release(shared.buffer);
  }
  shared = SharedImage();
}

void FrameGenerator::DestroyContext() {
  if (context_ >= 0) {
    if (api_->wait(context_, kFenceTimeoutNs) != 0) {
      REXLOG_WARN("[framegen] Bloodframe's last frame did not finish within 1 s");
    }
    api_->destroy_context(context_);
    context_ = -1;
  }
  for (SharedImage& input : inputs_) {
    DestroySharedImage(input);
  }
  DestroySharedImage(output_);
  context_extent_ = {};
  next_input_ = 0;
  first_present_ = true;
}

bool FrameGenerator::EnsureContext(VkExtent2D extent) {
  if (context_ >= 0 && extent.width == context_extent_.width && extent.height == context_extent_.height) {
    return true;
  }
  DestroyContext();
  if (!CreateSharedImage(inputs_[0], input_usage_, extent) ||
      !CreateSharedImage(inputs_[1], input_usage_, extent) ||
      !CreateSharedImage(output_, output_usage_, extent)) {
    DestroyContext();
    return Fail("cannot create the shared AHardwareBuffer images");
  }
  AHardwareBuffer* outputs[1] = {output_.buffer};
  char error[kErrorLength] = {};
  context_ = api_->create_context(inputs_[0].buffer, inputs_[1].buffer, outputs, 1, extent.width, extent.height,
                                  kSharedFormatRgba8, error, sizeof(error));
  if (context_ < 0) {
    DestroyContext();
    return Fail(std::string("Bloodframe could not make a context: ") + error);
  }
  context_extent_ = extent;
  char shader_reason[kErrorLength] = {};
  // The shaders are compiled with the first context and may have fallen back to another set.
  const int shader_set = api_->shader_set(shader_reason, sizeof(shader_reason));
  REXLOG_INFO("[framegen] context {}x{}, shader set {} ({})", extent.width, extent.height, shader_set,
              shader_reason);
  return true;
}

namespace {
VkImageMemoryBarrier Barrier(VkImage image, VkAccessFlags src_access, VkAccessFlags dst_access,
                             VkImageLayout old_layout, VkImageLayout new_layout, uint32_t src_family,
                             uint32_t dst_family) {
  VkImageMemoryBarrier barrier = {};
  barrier.sType = VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
  barrier.srcAccessMask = src_access;
  barrier.dstAccessMask = dst_access;
  barrier.oldLayout = old_layout;
  barrier.newLayout = new_layout;
  barrier.srcQueueFamilyIndex = src_family;
  barrier.dstQueueFamilyIndex = dst_family;
  barrier.image = image;
  barrier.subresourceRange = util::InitializeSubresourceRange();
  return barrier;
}

VkImageBlit FullBlit(VkExtent2D extent) {
  VkImageBlit blit = {};
  blit.srcSubresource.aspectMask = VK_IMAGE_ASPECT_COLOR_BIT;
  blit.srcSubresource.layerCount = 1;
  blit.srcOffsets[1] = {int32_t(extent.width), int32_t(extent.height), 1};
  blit.dstSubresource = blit.srcSubresource;
  blit.dstOffsets[1] = blit.srcOffsets[1];
  return blit;
}

bool BeginCommandBuffer(const VulkanDevice::Functions& dfn, VkDevice device, VkCommandPool pool,
                        VkCommandBuffer buffer) {
  if (dfn.vkResetCommandPool(device, pool, 0) != VK_SUCCESS) {
    return false;
  }
  VkCommandBufferBeginInfo begin_info = {};
  begin_info.sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO;
  begin_info.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
  return dfn.vkBeginCommandBuffer(buffer, &begin_info) == VK_SUCCESS;
}
}  // namespace

bool FrameGenerator::Submit() {
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const VkDevice device = vulkan_device_->device();
  if (dfn.vkEndCommandBuffer(command_buffer_) != VK_SUCCESS) {
    return false;
  }
  VkSubmitInfo submit_info = {};
  submit_info.sType = VK_STRUCTURE_TYPE_SUBMIT_INFO;
  submit_info.commandBufferCount = 1;
  submit_info.pCommandBuffers = &command_buffer_;
  {
    // The presenter's queue: the game's frame was written by earlier submissions to it, so they come first.
    const VulkanDevice::Queue::Acquisition queue =
        vulkan_device_->AcquireQueue(vulkan_device_->queue_family_graphics_compute(), 0);
    if (dfn.vkQueueSubmit(queue.queue(), 1, &submit_info, fence_) != VK_SUCCESS) {
      return false;
    }
  }
  const bool done = dfn.vkWaitForFences(device, 1, &fence_, VK_TRUE, kFenceTimeoutNs) == VK_SUCCESS;
  dfn.vkResetFences(device, 1, &fence_);
  return done;
}

bool FrameGenerator::CopyIntoInput(VkImage source, SharedImage& input, VkExtent2D extent) {
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const uint32_t family = vulkan_device_->queue_family_graphics_compute();
  if (!BeginCommandBuffer(dfn, vulkan_device_->device(), command_pool_, command_buffer_)) {
    return false;
  }
  // The game's frame: from the presenter's internal state to a copy source and back (as CaptureGuestOutput).
  // The input: its first use discards (UNDEFINED, no owner yet); afterwards it is taken back from Bloodframe.
  VkImageMemoryBarrier acquire[2] = {
      Barrier(source, VulkanPresenter::kGuestOutputInternalAccessMask, VK_ACCESS_TRANSFER_READ_BIT,
              VulkanPresenter::kGuestOutputInternalLayout, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
              VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED),
      input.initialized
          ? Barrier(input.image, 0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_IMAGE_LAYOUT_GENERAL,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_QUEUE_FAMILY_EXTERNAL, family)
          : Barrier(input.image, 0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_IMAGE_LAYOUT_UNDEFINED,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED),
  };
  dfn.vkCmdPipelineBarrier(command_buffer_,
                           VulkanPresenter::kGuestOutputInternalStageMask | VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                           VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 2, acquire);
  const VkImageBlit blit = FullBlit(extent);
  api_->vkCmdBlitImage(command_buffer_, source, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, input.image,
                       VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
  const VkImageMemoryBarrier restore_source =
      Barrier(source, VK_ACCESS_TRANSFER_READ_BIT, VulkanPresenter::kGuestOutputInternalAccessMask,
              VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VulkanPresenter::kGuestOutputInternalLayout,
              VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED);
  dfn.vkCmdPipelineBarrier(command_buffer_, VK_PIPELINE_STAGE_TRANSFER_BIT,
                           VulkanPresenter::kGuestOutputInternalStageMask, 0, 0, nullptr, 0, nullptr, 1,
                           &restore_source);
  // Handed to Bloodframe in GENERAL (its convention, framegen/v3.1_src/context.cpp).
  const VkImageMemoryBarrier release_input =
      Barrier(input.image, VK_ACCESS_TRANSFER_WRITE_BIT, 0, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
              VK_IMAGE_LAYOUT_GENERAL, family, VK_QUEUE_FAMILY_EXTERNAL);
  dfn.vkCmdPipelineBarrier(command_buffer_, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                           0, 0, nullptr, 0, nullptr, 1, &release_input);
  if (!Submit()) {
    return false;
  }
  input.initialized = true;
  return true;
}

bool FrameGenerator::CopyFromOutput(SharedImage& output, VkImage destination, VkExtent2D extent) {
  const VulkanDevice::Functions& dfn = vulkan_device_->functions();
  const uint32_t family = vulkan_device_->queue_family_graphics_compute();
  if (!BeginCommandBuffer(dfn, vulkan_device_->device(), command_pool_, command_buffer_)) {
    return false;
  }
  // The output is always written and released by Bloodframe first, so it is always taken back from it.
  VkImageMemoryBarrier acquire[2] = {
      Barrier(output.image, 0, VK_ACCESS_TRANSFER_READ_BIT, VK_IMAGE_LAYOUT_GENERAL,
              VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_QUEUE_FAMILY_EXTERNAL, family),
      // The whole destination is overwritten; the presenter's last read of it was awaited by the caller.
      Barrier(destination, 0, VK_ACCESS_TRANSFER_WRITE_BIT, VK_IMAGE_LAYOUT_UNDEFINED,
              VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED),
  };
  dfn.vkCmdPipelineBarrier(command_buffer_, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0,
                           0, nullptr, 0, nullptr, 2, acquire);
  const VkImageBlit blit = FullBlit(extent);
  api_->vkCmdBlitImage(command_buffer_, output.image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, destination,
                       VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 1, &blit, VK_FILTER_NEAREST);
  const VkImageMemoryBarrier to_presenter =
      Barrier(destination, VK_ACCESS_TRANSFER_WRITE_BIT, VulkanPresenter::kGuestOutputInternalAccessMask,
              VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VulkanPresenter::kGuestOutputInternalLayout,
              VK_QUEUE_FAMILY_IGNORED, VK_QUEUE_FAMILY_IGNORED);
  dfn.vkCmdPipelineBarrier(command_buffer_, VK_PIPELINE_STAGE_TRANSFER_BIT,
                           VulkanPresenter::kGuestOutputInternalStageMask, 0, 0, nullptr, 0, nullptr, 1,
                           &to_presenter);
  const VkImageMemoryBarrier release_output =
      Barrier(output.image, VK_ACCESS_TRANSFER_READ_BIT, 0, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
              VK_IMAGE_LAYOUT_GENERAL, family, VK_QUEUE_FAMILY_EXTERNAL);
  dfn.vkCmdPipelineBarrier(command_buffer_, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,
                           0, 0, nullptr, 0, nullptr, 1, &release_output);
  return Submit();
}

bool FrameGenerator::Generate(VkImage source, VkImage destination, VkExtent2D extent) {
  if (failed_ || !EnsureContext(extent)) {
    return false;
  }
  // Bloodframe reads in0, in1, in0... in that order (bb_lsfg.h); the previous present is complete (its sync
  // files were waited for), so this input is free.
  SharedImage& input = inputs_[next_input_];
  if (!CopyIntoInput(source, input, extent)) {
    return Fail("the copy of the game's frame did not finish");
  }
  next_input_ ^= 1;

  const uint32_t count = first_present_ ? 0 : 1;
  BbLsfgPresent present = {};
  char error[kErrorLength] = {};
  if (api_->present(context_, -1, count, &present, error, sizeof(error)) != 0) {
    return Fail(std::string("bb_lsfg_present failed: ") + error);
  }
  first_present_ = false;
  // All the same completion (one batch); with gpu_synced 0 they are -1 and the call already waited.
  bool completed = WaitAndCloseSyncFile(present.batch_complete_fd);
  for (int fd : present.out_ready_fd) {
    completed &= WaitAndCloseSyncFile(fd);
  }
  if (!completed) {
    return Fail("Bloodframe's frame did not finish within 1 s");
  }
  if (count == 0) {
    return false;
  }
  if (!CopyFromOutput(output_, destination, extent)) {
    return Fail("the copy of the generated frame did not finish");
  }
  return true;
}

}  // namespace rex::ui::vulkan
