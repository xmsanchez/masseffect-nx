// NativeActivity that creates a Vulkan swapchain on the real Android window and presents a clear colour for a few
// hundred frames, the way the SDK's presenter (sdk/src/ui/vulkan/vulkan_presenter.cpp) sets one up: VK_KHR_android_surface,
// R8G8B8A8 preferred, minImageCount + 1, colour attachment usage, present-mode priority IMMEDIATE > MAILBOX >
// FIFO_RELAXED > FIFO, and a swapchain recreation (as on a resize or rotation). Results go to logcat, tag RexSwapchain.
//
//   tests/android/swapchain_test/run_swapchain_test.sh
#include <android/log.h>
#include <android/native_activity.h>
#include <android_native_app_glue.h>
#include <vulkan/vulkan.h>
#include <vulkan/vulkan_android.h>

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <vector>

#define LOG(...) __android_log_print(ANDROID_LOG_INFO, "RexSwapchain", __VA_ARGS__)
#define FAIL(...)                                                      \
  do {                                                                 \
    __android_log_print(ANDROID_LOG_ERROR, "RexSwapchain", __VA_ARGS__); \
    LOG("RESULT: FAIL");                                               \
    return false;                                                      \
  } while (0)

namespace {

constexpr uint32_t kFrames = 300;
constexpr uint32_t kRecreateAtFrame = 150;

struct Context {
  VkInstance instance = VK_NULL_HANDLE;
  VkSurfaceKHR surface = VK_NULL_HANDLE;
  VkPhysicalDevice physical = VK_NULL_HANDLE;
  VkDevice device = VK_NULL_HANDLE;
  uint32_t family = 0;
  VkQueue queue = VK_NULL_HANDLE;
  VkSwapchainKHR swapchain = VK_NULL_HANDLE;
  VkFormat format = VK_FORMAT_UNDEFINED;
  VkExtent2D extent = {};
  std::vector<VkImage> images;
  VkCommandPool pool = VK_NULL_HANDLE;
  std::vector<VkCommandBuffer> command_buffers;
  VkSemaphore acquire_semaphore = VK_NULL_HANDLE;
  std::vector<VkSemaphore> render_semaphores;
  VkFence fence = VK_NULL_HANDLE;
  VkPresentModeKHR present_mode = VK_PRESENT_MODE_FIFO_KHR;
  uint32_t suboptimal_count = 0;
};

const char* ModeName(VkPresentModeKHR mode) {
  switch (mode) {
    case VK_PRESENT_MODE_IMMEDIATE_KHR: return "IMMEDIATE";
    case VK_PRESENT_MODE_MAILBOX_KHR: return "MAILBOX";
    case VK_PRESENT_MODE_FIFO_KHR: return "FIFO";
    case VK_PRESENT_MODE_FIFO_RELAXED_KHR: return "FIFO_RELAXED";
    default: return "other";
  }
}

bool CreateSwapchain(Context& c, VkSwapchainKHR old) {
  VkSurfaceCapabilitiesKHR caps;
  vkGetPhysicalDeviceSurfaceCapabilitiesKHR(c.physical, c.surface, &caps);
  LOG("surface caps: images %u..%u, current %ux%u, min %ux%u, max %ux%u, currentTransform 0x%x, supportedTransforms 0x%x, "
      "usage 0x%x, compositeAlpha 0x%x",
      caps.minImageCount, caps.maxImageCount, caps.currentExtent.width, caps.currentExtent.height,
      caps.minImageExtent.width, caps.minImageExtent.height, caps.maxImageExtent.width, caps.maxImageExtent.height,
      caps.currentTransform, caps.supportedTransforms, caps.supportedUsageFlags, caps.supportedCompositeAlpha);

  uint32_t format_count = 0;
  vkGetPhysicalDeviceSurfaceFormatsKHR(c.physical, c.surface, &format_count, nullptr);
  std::vector<VkSurfaceFormatKHR> formats(format_count);
  vkGetPhysicalDeviceSurfaceFormatsKHR(c.physical, c.surface, &format_count, formats.data());
  std::string format_list;
  for (const auto& f : formats) format_list += std::to_string(f.format) + "/" + std::to_string(f.colorSpace) + " ";
  LOG("surface formats (format/colorspace): %s", format_list.c_str());
  VkSurfaceFormatKHR chosen = formats[0];
  for (const auto& f : formats) {  // the presenter lists R8G8B8A8 first on Android
    if (f.format == VK_FORMAT_R8G8B8A8_UNORM && f.colorSpace == VK_COLOR_SPACE_SRGB_NONLINEAR_KHR) {
      chosen = f;
      break;
    }
  }

  uint32_t mode_count = 0;
  vkGetPhysicalDeviceSurfacePresentModesKHR(c.physical, c.surface, &mode_count, nullptr);
  std::vector<VkPresentModeKHR> modes(mode_count);
  vkGetPhysicalDeviceSurfacePresentModesKHR(c.physical, c.surface, &mode_count, modes.data());
  std::string mode_list;
  for (auto m : modes) mode_list += std::string(ModeName(m)) + " ";
  LOG("present modes: %s", mode_list.c_str());
  c.present_mode = VK_PRESENT_MODE_FIFO_KHR;
  for (VkPresentModeKHR wanted : {VK_PRESENT_MODE_IMMEDIATE_KHR, VK_PRESENT_MODE_MAILBOX_KHR, VK_PRESENT_MODE_FIFO_RELAXED_KHR}) {
    for (auto m : modes) {
      if (m == wanted) {
        c.present_mode = wanted;
        goto mode_chosen;
      }
    }
  }
mode_chosen:

  c.extent = caps.currentExtent;
  if (c.extent.width == 0xFFFFFFFF) c.extent = caps.minImageExtent;
  uint32_t image_count = caps.minImageCount + 1;
  if (caps.maxImageCount && image_count > caps.maxImageCount) image_count = caps.maxImageCount;

  VkSwapchainCreateInfoKHR info{VK_STRUCTURE_TYPE_SWAPCHAIN_CREATE_INFO_KHR};
  info.surface = c.surface;
  info.minImageCount = image_count;
  info.imageFormat = chosen.format;
  info.imageColorSpace = chosen.colorSpace;
  info.imageExtent = c.extent;
  info.imageArrayLayers = 1;
  info.imageUsage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
  info.imageSharingMode = VK_SHARING_MODE_EXCLUSIVE;
  // As the presenter does: IDENTITY whenever it is supported, so the compositor rotates (a handheld panel is often
  // mounted rotated: currentTransform 0x2 = ROTATE_90). VK_SUBOPTIMAL_KHR is counted, not acted on.
  info.preTransform = (caps.supportedTransforms & VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR)
                          ? VK_SURFACE_TRANSFORM_IDENTITY_BIT_KHR
                          : VK_SURFACE_TRANSFORM_INHERIT_BIT_KHR;
  info.compositeAlpha = VK_COMPOSITE_ALPHA_OPAQUE_BIT_KHR;
  info.presentMode = c.present_mode;
  info.clipped = VK_TRUE;
  info.oldSwapchain = old;
  c.format = chosen.format;
  if (vkCreateSwapchainKHR(c.device, &info, nullptr, &c.swapchain) != VK_SUCCESS) FAIL("vkCreateSwapchainKHR failed");
  if (old != VK_NULL_HANDLE) vkDestroySwapchainKHR(c.device, old, nullptr);

  uint32_t count = 0;
  vkGetSwapchainImagesKHR(c.device, c.swapchain, &count, nullptr);
  c.images.resize(count);
  vkGetSwapchainImagesKHR(c.device, c.swapchain, &count, c.images.data());
  LOG("swapchain: %ux%u, format %d, %u images (asked %u), mode %s", c.extent.width, c.extent.height, int(c.format),
      count, image_count, ModeName(c.present_mode));
  return true;
}

bool Init(Context& c, ANativeWindow* window) {
  const char* instance_extensions[] = {VK_KHR_SURFACE_EXTENSION_NAME, VK_KHR_ANDROID_SURFACE_EXTENSION_NAME};
  VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
  app.apiVersion = VK_API_VERSION_1_1;
  VkInstanceCreateInfo ici{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
  ici.pApplicationInfo = &app;
  ici.enabledExtensionCount = 2;
  ici.ppEnabledExtensionNames = instance_extensions;
  if (vkCreateInstance(&ici, nullptr, &c.instance) != VK_SUCCESS) FAIL("vkCreateInstance failed");

  VkAndroidSurfaceCreateInfoKHR sci{VK_STRUCTURE_TYPE_ANDROID_SURFACE_CREATE_INFO_KHR};
  sci.window = window;
  if (vkCreateAndroidSurfaceKHR(c.instance, &sci, nullptr, &c.surface) != VK_SUCCESS) FAIL("vkCreateAndroidSurfaceKHR failed");

  uint32_t device_count = 1;
  vkEnumeratePhysicalDevices(c.instance, &device_count, &c.physical);
  if (device_count == 0) FAIL("no physical device");
  VkPhysicalDeviceProperties props;
  vkGetPhysicalDeviceProperties(c.physical, &props);
  LOG("device: %s, Vulkan %u.%u.%u", props.deviceName, VK_VERSION_MAJOR(props.apiVersion), VK_VERSION_MINOR(props.apiVersion),
      VK_VERSION_PATCH(props.apiVersion));

  uint32_t family_count = 0;
  vkGetPhysicalDeviceQueueFamilyProperties(c.physical, &family_count, nullptr);
  std::vector<VkQueueFamilyProperties> families(family_count);
  vkGetPhysicalDeviceQueueFamilyProperties(c.physical, &family_count, families.data());
  bool found = false;
  for (uint32_t i = 0; i < family_count && !found; ++i) {
    VkBool32 present = VK_FALSE;
    vkGetPhysicalDeviceSurfaceSupportKHR(c.physical, i, c.surface, &present);
    if (present && (families[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) && (families[i].queueFlags & VK_QUEUE_COMPUTE_BIT)) {
      c.family = i;
      found = true;
    }
  }
  if (!found) FAIL("no graphics+compute+present queue family");

  float priority = 1.0f;
  VkDeviceQueueCreateInfo qci{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
  qci.queueFamilyIndex = c.family;
  qci.queueCount = 1;
  qci.pQueuePriorities = &priority;
  const char* device_extensions[] = {VK_KHR_SWAPCHAIN_EXTENSION_NAME};
  VkDeviceCreateInfo dci{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
  dci.queueCreateInfoCount = 1;
  dci.pQueueCreateInfos = &qci;
  dci.enabledExtensionCount = 1;
  dci.ppEnabledExtensionNames = device_extensions;
  if (vkCreateDevice(c.physical, &dci, nullptr, &c.device) != VK_SUCCESS) FAIL("vkCreateDevice failed");
  vkGetDeviceQueue(c.device, c.family, 0, &c.queue);

  VkCommandPoolCreateInfo pci{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
  pci.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
  pci.queueFamilyIndex = c.family;
  vkCreateCommandPool(c.device, &pci, nullptr, &c.pool);
  VkSemaphoreCreateInfo semi{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
  vkCreateSemaphore(c.device, &semi, nullptr, &c.acquire_semaphore);
  VkFenceCreateInfo fi{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
  fi.flags = VK_FENCE_CREATE_SIGNALED_BIT;
  vkCreateFence(c.device, &fi, nullptr, &c.fence);
  return CreateSwapchain(c, VK_NULL_HANDLE);
}

bool RenderFrame(Context& c, uint32_t frame, bool& needs_recreate) {
  vkWaitForFences(c.device, 1, &c.fence, VK_TRUE, UINT64_MAX);
  uint32_t index = 0;
  VkResult r = vkAcquireNextImageKHR(c.device, c.swapchain, UINT64_MAX, c.acquire_semaphore, VK_NULL_HANDLE, &index);
  if (r == VK_ERROR_OUT_OF_DATE_KHR) {
    needs_recreate = true;
    return true;
  }
  if (r == VK_SUBOPTIMAL_KHR) {
    ++c.suboptimal_count;
  } else if (r != VK_SUCCESS) {
    FAIL("vkAcquireNextImageKHR failed: %d", int(r));
  }
  vkResetFences(c.device, 1, &c.fence);

  if (c.render_semaphores.size() != c.images.size()) {
    VkSemaphoreCreateInfo semi{VK_STRUCTURE_TYPE_SEMAPHORE_CREATE_INFO};
    for (VkSemaphore s : c.render_semaphores) vkDestroySemaphore(c.device, s, nullptr);
    c.render_semaphores.assign(c.images.size(), VK_NULL_HANDLE);
    for (auto& s : c.render_semaphores) vkCreateSemaphore(c.device, &semi, nullptr, &s);
    if (!c.command_buffers.empty()) vkFreeCommandBuffers(c.device, c.pool, uint32_t(c.command_buffers.size()), c.command_buffers.data());
    c.command_buffers.assign(c.images.size(), VK_NULL_HANDLE);
    VkCommandBufferAllocateInfo cai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
    cai.commandPool = c.pool;
    cai.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
    cai.commandBufferCount = uint32_t(c.images.size());
    vkAllocateCommandBuffers(c.device, &cai, c.command_buffers.data());
  }
  VkCommandBuffer cb = c.command_buffers[index];
  vkResetCommandBuffer(cb, 0);
  VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
  begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
  vkBeginCommandBuffer(cb, &begin);
  VkImageMemoryBarrier barrier{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
  barrier.image = c.images[index];
  barrier.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
  barrier.srcQueueFamilyIndex = barrier.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
  barrier.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
  barrier.newLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
  barrier.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
  vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
  const float t = float(frame % 120) / 120.0f;
  VkClearColorValue color = {{t, 1.0f - t, 0.25f, 1.0f}};
  vkCmdClearColorImage(cb, c.images[index], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, &color, 1, &barrier.subresourceRange);
  barrier.oldLayout = VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
  barrier.newLayout = VK_IMAGE_LAYOUT_PRESENT_SRC_KHR;
  barrier.srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
  barrier.dstAccessMask = 0;
  vkCmdPipelineBarrier(cb, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT, 0, 0, nullptr, 0, nullptr, 1, &barrier);
  vkEndCommandBuffer(cb);

  const VkPipelineStageFlags wait_stage = VK_PIPELINE_STAGE_TRANSFER_BIT;
  VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
  submit.waitSemaphoreCount = 1;
  submit.pWaitSemaphores = &c.acquire_semaphore;
  submit.pWaitDstStageMask = &wait_stage;
  submit.commandBufferCount = 1;
  submit.pCommandBuffers = &cb;
  submit.signalSemaphoreCount = 1;
  submit.pSignalSemaphores = &c.render_semaphores[index];
  if (vkQueueSubmit(c.queue, 1, &submit, c.fence) != VK_SUCCESS) FAIL("vkQueueSubmit failed");

  VkPresentInfoKHR present{VK_STRUCTURE_TYPE_PRESENT_INFO_KHR};
  present.waitSemaphoreCount = 1;
  present.pWaitSemaphores = &c.render_semaphores[index];
  present.swapchainCount = 1;
  present.pSwapchains = &c.swapchain;
  present.pImageIndices = &index;
  r = vkQueuePresentKHR(c.queue, &present);
  if (r == VK_ERROR_OUT_OF_DATE_KHR) {
    needs_recreate = true;
  } else if (r == VK_SUBOPTIMAL_KHR) {
    ++c.suboptimal_count;
  } else if (r != VK_SUCCESS) {
    FAIL("vkQueuePresentKHR failed: %d", int(r));
  }
  return true;
}

bool Run(ANativeWindow* window) {
  Context c;
  if (!Init(c, window)) return false;
  const auto start = std::chrono::steady_clock::now();
  uint32_t recreations = 0;
  for (uint32_t frame = 0; frame < kFrames; ++frame) {
    bool needs_recreate = frame == kRecreateAtFrame;  // deliberate recreation, like a resize
    if (!RenderFrame(c, frame, needs_recreate)) return false;
    if (needs_recreate) {
      vkDeviceWaitIdle(c.device);
      if (!CreateSwapchain(c, c.swapchain)) return false;
      ++recreations;
    }
  }
  vkDeviceWaitIdle(c.device);
  const double seconds = std::chrono::duration<double>(std::chrono::steady_clock::now() - start).count();
  LOG("presented %u frames in %.2f s (%.1f fps), %u swapchain recreation(s), %u SUBOPTIMAL result(s)", kFrames, seconds,
      kFrames / seconds, recreations, c.suboptimal_count);
  LOG("RESULT: PASS");
  return true;
}

void OnCommand(android_app* app, int32_t command) {
  if (command == APP_CMD_INIT_WINDOW && app->window && !app->userData) {
    app->userData = app;  // run once
    Run(app->window);
    ANativeActivity_finish(app->activity);
  }
}

}  // namespace

void android_main(android_app* app) {
  app->onAppCmd = OnCommand;
  while (!app->destroyRequested) {
    int events = 0;
    android_poll_source* source = nullptr;
    while (ALooper_pollOnce(-1, nullptr, &events, reinterpret_cast<void**>(&source)) >= 0) {
      if (source) source->process(app, source);
      if (app->destroyRequested) return;
    }
  }
}
