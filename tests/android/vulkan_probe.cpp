// Headless Vulkan capability probe for the Android port: checks every device feature, limit, format and
// extension the native renderer (app/src/native/masseffect) and the SDK Vulkan device code depend on, and
// prints one verdict line per requirement. Runs from `adb shell`, no window needed.
//
//   tests/android/run_probe.sh        (builds with the NDK, pushes and runs on the connected device)
#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>

#include <dlfcn.h>

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>

namespace {

int g_hard_failures = 0;
int g_soft_failures = 0;

enum class Need { kHard, kSoft };

void Verdict(Need need, bool ok, const char* name, const std::string& detail) {
  if (!ok) {
    (need == Need::kHard ? g_hard_failures : g_soft_failures)++;
  }
  std::printf("  [%s] %-52s %s\n", ok ? " ok " : (need == Need::kHard ? "FAIL" : "warn"), name,
              detail.c_str());
}

template <typename T>
std::string Num(T value) {
  return std::to_string(value);
}

bool HasExtension(const std::vector<VkExtensionProperties>& list, const char* name) {
  return std::any_of(list.begin(), list.end(),
                     [&](const VkExtensionProperties& e) { return !std::strcmp(e.extensionName, name); });
}

PFN_vkGetInstanceProcAddr g_gipa;
template <typename T>
T Instance(VkInstance instance, const char* name) {
  return reinterpret_cast<T>(g_gipa(instance, name));
}

}  // namespace

int main() {
  void* library = dlopen("libvulkan.so", RTLD_NOW);
  if (!library) {
    std::printf("no libvulkan.so: %s\n", dlerror());
    return 2;
  }
  g_gipa = reinterpret_cast<PFN_vkGetInstanceProcAddr>(dlsym(library, "vkGetInstanceProcAddr"));
  auto enumerate_version = Instance<PFN_vkEnumerateInstanceVersion>(nullptr, "vkEnumerateInstanceVersion");
  uint32_t instance_version = VK_API_VERSION_1_0;
  if (enumerate_version) enumerate_version(&instance_version);

  auto enum_instance_ext =
      Instance<PFN_vkEnumerateInstanceExtensionProperties>(nullptr, "vkEnumerateInstanceExtensionProperties");
  uint32_t count = 0;
  enum_instance_ext(nullptr, &count, nullptr);
  std::vector<VkExtensionProperties> instance_extensions(count);
  enum_instance_ext(nullptr, &count, instance_extensions.data());

  VkApplicationInfo app = {VK_STRUCTURE_TYPE_APPLICATION_INFO};
  app.apiVersion = instance_version >= VK_API_VERSION_1_3 ? VK_API_VERSION_1_3 : instance_version;
  VkInstanceCreateInfo instance_info = {VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
  instance_info.pApplicationInfo = &app;
  auto create_instance = Instance<PFN_vkCreateInstance>(nullptr, "vkCreateInstance");
  VkInstance instance = VK_NULL_HANDLE;
  if (create_instance(&instance_info, nullptr, &instance) != VK_SUCCESS) {
    std::printf("vkCreateInstance failed\n");
    return 2;
  }
  auto enum_devices = Instance<PFN_vkEnumeratePhysicalDevices>(instance, "vkEnumeratePhysicalDevices");
  auto get_props = Instance<PFN_vkGetPhysicalDeviceProperties>(instance, "vkGetPhysicalDeviceProperties");
  auto get_features2 = Instance<PFN_vkGetPhysicalDeviceFeatures2>(instance, "vkGetPhysicalDeviceFeatures2");
  auto get_props2 = Instance<PFN_vkGetPhysicalDeviceProperties2>(instance, "vkGetPhysicalDeviceProperties2");
  auto get_format = Instance<PFN_vkGetPhysicalDeviceFormatProperties>(instance, "vkGetPhysicalDeviceFormatProperties");
  auto get_memory = Instance<PFN_vkGetPhysicalDeviceMemoryProperties>(instance, "vkGetPhysicalDeviceMemoryProperties");
  auto enum_device_ext =
      Instance<PFN_vkEnumerateDeviceExtensionProperties>(instance, "vkEnumerateDeviceExtensionProperties");
  auto get_queues =
      Instance<PFN_vkGetPhysicalDeviceQueueFamilyProperties>(instance, "vkGetPhysicalDeviceQueueFamilyProperties");

  uint32_t device_count = 0;
  enum_devices(instance, &device_count, nullptr);
  std::vector<VkPhysicalDevice> devices(device_count);
  enum_devices(instance, &device_count, devices.data());

  std::printf("instance: Vulkan %u.%u.%u, %u physical device(s)\n", VK_VERSION_MAJOR(instance_version),
              VK_VERSION_MINOR(instance_version), VK_VERSION_PATCH(instance_version), device_count);
  Verdict(Need::kHard, HasExtension(instance_extensions, "VK_KHR_surface"), "instance VK_KHR_surface", "");
  Verdict(Need::kHard, HasExtension(instance_extensions, "VK_KHR_android_surface"),
          "instance VK_KHR_android_surface", "");

  for (VkPhysicalDevice device : devices) {
    VkPhysicalDeviceProperties props;
    get_props(device, &props);
    std::printf("\ndevice: %s  (vendor 0x%04x, device 0x%04x, driver 0x%08x, type %d)\n", props.deviceName,
                props.vendorID, props.deviceID, props.driverVersion, int(props.deviceType));
    std::printf("api: %u.%u.%u\n", VK_VERSION_MAJOR(props.apiVersion), VK_VERSION_MINOR(props.apiVersion),
                VK_VERSION_PATCH(props.apiVersion));

    uint32_t extension_count = 0;
    enum_device_ext(device, nullptr, &extension_count, nullptr);
    std::vector<VkExtensionProperties> extensions(extension_count);
    enum_device_ext(device, nullptr, &extension_count, extensions.data());

    // --- features ---
    VkPhysicalDeviceVulkan13Features f13 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_3_FEATURES};
    VkPhysicalDeviceVulkan12Features f12 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES, &f13};
    VkPhysicalDeviceVulkan11Features f11 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_1_FEATURES, &f12};
    VkPhysicalDeviceExtendedDynamicState3FeaturesEXT eds3 = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_EXTENDED_DYNAMIC_STATE_3_FEATURES_EXT, &f11};
    // Extension-form structs, for devices below 1.2 (the same fields, other struct types).
    VkPhysicalDeviceBufferDeviceAddressFeaturesKHR bda_ext = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_BUFFER_DEVICE_ADDRESS_FEATURES_KHR};
    VkPhysicalDeviceDescriptorIndexingFeaturesEXT di_ext = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DESCRIPTOR_INDEXING_FEATURES_EXT};
    const bool core12 = props.apiVersion >= VK_API_VERSION_1_2;
    VkPhysicalDeviceFeatures2 features2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2};
    if (core12) {
      features2.pNext = &eds3;
    } else {
      bda_ext.pNext = &di_ext;
      features2.pNext = &bda_ext;
    }
    get_features2(device, &features2);
    const VkPhysicalDeviceFeatures& f = features2.features;

    std::printf("\nrequired by the native renderer (draws.cpp Initialize):\n");
    Verdict(Need::kHard, props.apiVersion >= VK_API_VERSION_1_1, "Vulkan >= 1.1", "");
    Verdict(Need::kSoft, core12, "Vulkan >= 1.2 (else extension path is used)", "");
    Verdict(Need::kHard, f.shaderInt64, "shaderInt64", "");
    Verdict(Need::kHard, f.shaderSampledImageArrayDynamicIndexing, "shaderSampledImageArrayDynamicIndexing", "");
    const bool bda = core12 ? f12.bufferDeviceAddress : bda_ext.bufferDeviceAddress;
    const bool rda = core12 ? f12.runtimeDescriptorArray : di_ext.runtimeDescriptorArray;
    const bool pb = core12 ? f12.descriptorBindingPartiallyBound : di_ext.descriptorBindingPartiallyBound;
    const bool uab = core12 ? f12.descriptorBindingSampledImageUpdateAfterBind
                            : di_ext.descriptorBindingSampledImageUpdateAfterBind;
    const bool uuwp = core12 ? f12.descriptorBindingUpdateUnusedWhilePending
                             : di_ext.descriptorBindingUpdateUnusedWhilePending;
    Verdict(Need::kHard, bda, "bufferDeviceAddress",
            core12 ? "(core)" : HasExtension(extensions, "VK_KHR_buffer_device_address") ? "(via VK_KHR_buffer_device_address)" : "(extension missing)");
    Verdict(Need::kHard, rda, "runtimeDescriptorArray", "");
    Verdict(Need::kHard, pb, "descriptorBindingPartiallyBound", "");
    Verdict(Need::kHard, uab, "descriptorBindingSampledImageUpdateAfterBind", "");
    Verdict(Need::kHard, uuwp, "descriptorBindingUpdateUnusedWhilePending", "");
    Verdict(Need::kHard, HasExtension(extensions, "VK_KHR_swapchain"), "VK_KHR_swapchain", "");

    std::printf("\nrequired by SDK device creation (vulkan_device.cpp):\n");
    Verdict(Need::kHard, f.independentBlend, "independentBlend", "");
    Verdict(Need::kHard, f.fragmentStoresAndAtomics, "fragmentStoresAndAtomics", "");
    Verdict(Need::kHard, f.vertexPipelineStoresAndAtomics, "vertexPipelineStoresAndAtomics", "");
    Verdict(Need::kSoft, f.geometryShader, "geometryShader (cvar vulkan_require_geometry_shader)", "");
    Verdict(Need::kSoft, f.fillModeNonSolid, "fillModeNonSolid (cvar vulkan_require_fill_mode_non_solid)", "");

    std::printf("\nused but not checked by the code today:\n");
    Verdict(Need::kHard, f.textureCompressionBC, "textureCompressionBC (BC1-BC5 used unconditionally)", "");
    Verdict(Need::kSoft, f.depthClamp, "depthClamp", "");
    Verdict(Need::kSoft, f.sampleRateShading, "sampleRateShading", "");
    Verdict(Need::kSoft, f.samplerAnisotropy, "samplerAnisotropy", "");
    Verdict(Need::kSoft, f.pipelineStatisticsQuery, "pipelineStatisticsQuery", "");
    Verdict(Need::kSoft, f.occlusionQueryPrecise, "occlusionQueryPrecise", "");
    Verdict(Need::kSoft, f.fullDrawIndexUint32, "fullDrawIndexUint32", "");

    std::printf("\noptional paths:\n");
    Verdict(Need::kSoft, props.apiVersion >= VK_API_VERSION_1_3 && f13.dynamicRendering, "dynamicRendering (1.3)", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_EXT_extended_dynamic_state3") &&
                             eds3.extendedDynamicState3ColorBlendEnable &&
                             eds3.extendedDynamicState3ColorBlendEquation &&
                             eds3.extendedDynamicState3ColorWriteMask,
            "EDS3 blend enable/equation/write mask", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_EXT_memory_budget"), "VK_EXT_memory_budget", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_EXT_fragment_shader_interlock"), "VK_EXT_fragment_shader_interlock", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_EXT_custom_border_color"), "VK_EXT_custom_border_color", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_EXT_robustness2"), "VK_EXT_robustness2", "");
    Verdict(Need::kSoft, HasExtension(extensions, "VK_KHR_maintenance4"), "VK_KHR_maintenance4", "");

    // --- limits ---
    VkPhysicalDeviceVulkan12Properties p12 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_PROPERTIES};
    VkPhysicalDeviceDescriptorIndexingPropertiesEXT di_props = {
        VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DESCRIPTOR_INDEXING_PROPERTIES_EXT};
    VkPhysicalDeviceProperties2 props2 = {VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2};
    props2.pNext = core12 ? static_cast<void*>(&p12) : static_cast<void*>(&di_props);
    get_props2(device, &props2);
    const VkPhysicalDeviceLimits& l = props.limits;
    const uint32_t uab_images = core12 ? p12.maxDescriptorSetUpdateAfterBindSampledImages
                                       : di_props.maxDescriptorSetUpdateAfterBindSampledImages;
    const uint32_t uab_stage_images = core12 ? p12.maxPerStageDescriptorUpdateAfterBindSampledImages
                                             : di_props.maxPerStageDescriptorUpdateAfterBindSampledImages;
    const uint32_t uab_samplers = core12 ? p12.maxDescriptorSetUpdateAfterBindSamplers
                                         : di_props.maxDescriptorSetUpdateAfterBindSamplers;
    const uint32_t uab_stage_samplers = core12 ? p12.maxPerStageDescriptorUpdateAfterBindSamplers
                                               : di_props.maxPerStageDescriptorUpdateAfterBindSamplers;
    const uint32_t uab_stage_resources = core12 ? p12.maxPerStageUpdateAfterBindResources
                                                : di_props.maxPerStageUpdateAfterBindResources;

    std::printf("\nlimits (renderer needs: 6 sets incl. optional set 5, 24 B push constants, heaps "
                "4096 2D + 16 3D + 64 cube images and 512 samplers, halved until accepted):\n");
    Verdict(Need::kHard, l.maxBoundDescriptorSets >= 5, "maxBoundDescriptorSets >= 5",
            "= " + Num(l.maxBoundDescriptorSets));
    Verdict(Need::kSoft, l.maxBoundDescriptorSets >= 6, "maxBoundDescriptorSets >= 6 (optional set 5)",
            "= " + Num(l.maxBoundDescriptorSets));
    Verdict(Need::kHard, l.maxPushConstantsSize >= 24, "maxPushConstantsSize >= 24", "= " + Num(l.maxPushConstantsSize));
    Verdict(Need::kSoft, uab_images >= 4176, "update-after-bind sampled images/set >= 4176", "= " + Num(uab_images));
    Verdict(Need::kSoft, uab_stage_images >= 4176, "update-after-bind sampled images/stage >= 4176", "= " + Num(uab_stage_images));
    Verdict(Need::kSoft, uab_samplers >= 512, "update-after-bind samplers/set >= 512", "= " + Num(uab_samplers));
    Verdict(Need::kSoft, uab_stage_samplers >= 512, "update-after-bind samplers/stage >= 512", "= " + Num(uab_stage_samplers));
    Verdict(Need::kSoft, uab_stage_resources >= 4800, "maxPerStageUpdateAfterBindResources >= 4800", "= " + Num(uab_stage_resources));
    Verdict(Need::kSoft, l.maxPerStageDescriptorSampledImages >= 4176, "maxPerStageDescriptorSampledImages >= 4176",
            "= " + Num(l.maxPerStageDescriptorSampledImages));
    Verdict(Need::kSoft, l.maxPerStageResources >= 4800, "maxPerStageResources >= 4800", "= " + Num(l.maxPerStageResources));
    Verdict(Need::kSoft, l.maxDescriptorSetUniformBuffersDynamic >= 3, "dynamic UBOs per set >= 3 (set 4)",
            "= " + Num(l.maxDescriptorSetUniformBuffersDynamic));
    std::printf("  info: maxStorageBufferRange=%u maxUniformBufferRange=%u maxImageDimension2D=%u "
                "maxFramebufferWidth=%u maxColorAttachments=%u\n",
                l.maxStorageBufferRange, l.maxUniformBufferRange, l.maxImageDimension2D, l.maxFramebufferWidth,
                l.maxColorAttachments);

    // --- formats ---
    auto format_ok = [&](VkFormat format, VkFormatFeatureFlags need) {
      VkFormatProperties fp;
      get_format(device, format, &fp);
      return (fp.optimalTilingFeatures & need) == need;
    };
    const VkFormatFeatureFlags sampled = VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT |
                                         VK_FORMAT_FEATURE_TRANSFER_SRC_BIT | VK_FORMAT_FEATURE_TRANSFER_DST_BIT;
    std::printf("\nformats:\n");
    Verdict(Need::kHard, format_ok(VK_FORMAT_BC1_RGBA_UNORM_BLOCK, sampled), "BC1 sampled", "");
    Verdict(Need::kHard, format_ok(VK_FORMAT_BC2_UNORM_BLOCK, sampled), "BC2 sampled", "");
    Verdict(Need::kHard, format_ok(VK_FORMAT_BC3_UNORM_BLOCK, sampled), "BC3 sampled", "");
    Verdict(Need::kHard, format_ok(VK_FORMAT_BC4_UNORM_BLOCK, sampled), "BC4 sampled", "");
    Verdict(Need::kHard, format_ok(VK_FORMAT_BC5_UNORM_BLOCK, sampled), "BC5 sampled", "");
    Verdict(Need::kSoft, format_ok(VK_FORMAT_D32_SFLOAT_S8_UINT, VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT),
            "D32S8 attachment+sampled", "");
    Verdict(Need::kSoft, format_ok(VK_FORMAT_D24_UNORM_S8_UINT, VK_FORMAT_FEATURE_DEPTH_STENCIL_ATTACHMENT_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT),
            "D24S8 attachment+sampled (optional, D32S8 is the fallback)", "");
    Verdict(Need::kSoft, format_ok(VK_FORMAT_A2B10G10R10_UNORM_PACK32, VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT), "A2B10G10R10 storage image", "");
    Verdict(Need::kSoft, format_ok(VK_FORMAT_R16G16B16A16_UINT, VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT | VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT), "R16G16B16A16_UINT storage+sampled (raw64)", "");
    Verdict(Need::kHard, format_ok(VK_FORMAT_R8G8B8A8_UNORM, VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT | VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT), "R8G8B8A8 color+blend+storage", "");
    Verdict(Need::kSoft, format_ok(VK_FORMAT_R16G16B16A16_SFLOAT, VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BLEND_BIT), "R16G16B16A16F color+blend", "");

    // --- queues and memory ---
    uint32_t queue_count = 0;
    get_queues(device, &queue_count, nullptr);
    std::vector<VkQueueFamilyProperties> queues(queue_count);
    get_queues(device, &queue_count, queues.data());
    bool graphics_compute = false;
    for (const auto& q : queues) {
      graphics_compute |= (q.queueFlags & VK_QUEUE_GRAPHICS_BIT) && (q.queueFlags & VK_QUEUE_COMPUTE_BIT);
    }
    std::printf("\nqueues and memory:\n");
    Verdict(Need::kHard, graphics_compute, "graphics+compute queue family", "");
    VkPhysicalDeviceMemoryProperties mem;
    get_memory(device, &mem);
    bool host_coherent = false, host_cached = false, device_local = false;
    for (uint32_t i = 0; i < mem.memoryTypeCount; ++i) {
      const auto flags = mem.memoryTypes[i].propertyFlags;
      host_coherent |= (flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) && (flags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
      host_cached |= (flags & VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT) && (flags & VK_MEMORY_PROPERTY_HOST_CACHED_BIT);
      device_local |= (flags & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) != 0;
    }
    Verdict(Need::kHard, host_coherent || host_cached, "host-visible memory type", "");
    Verdict(Need::kSoft, host_coherent, "host-visible + coherent memory type", "");
    Verdict(Need::kSoft, host_cached, "host-visible + cached memory type", "");
    Verdict(Need::kHard, device_local, "device-local memory type", "");
    for (uint32_t i = 0; i < mem.memoryHeapCount; ++i) {
      std::printf("  info: heap %u: %llu MiB%s\n", i, (unsigned long long)(mem.memoryHeaps[i].size >> 20),
                  (mem.memoryHeaps[i].flags & VK_MEMORY_HEAP_DEVICE_LOCAL_BIT) ? " device-local" : "");
    }
  }
  std::printf("\nsummary: %d hard failure(s), %d warning(s)\n", g_hard_failures, g_soft_failures);
  return g_hard_failures == 0 ? 0 : 1;
}
