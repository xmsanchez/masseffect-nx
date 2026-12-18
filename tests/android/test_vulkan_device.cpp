// The SDK's Vulkan device selection as the native renderer uses it (vulkan_native_shader_features on, GPU emulation
// and presentation requested): it must accept the Android GPU and report the capabilities the renderer checks.
#include <cstdio>

#include <rex/cvar.h>
#include <rex/ui/vulkan/device.h>
#include <rex/ui/vulkan/provider.h>

#include "test_support.h"

namespace {

void NativeRendererDeviceIsCreated() {
  rex::cvar::SetFlagByName("vulkan_native_shader_features", "true");
  auto provider = rex::ui::vulkan::VulkanProvider::Create(true, true);
  CHECK(provider != nullptr);
  if (!provider) {
    return;
  }
  const auto& p = provider->vulkan_device()->properties();
  const uint32_t api = p.apiVersion;
  std::printf("    %s: Vulkan %u.%u, %u bound sets, push constants %u B, BC %s, vertex stores %s\n", p.deviceName,
              VK_VERSION_MAJOR(api), VK_VERSION_MINOR(api), p.maxBoundDescriptorSets, p.maxPushConstantsSize,
              p.textureCompressionBC ? "yes" : "NO", p.vertexPipelineStoresAndAtomics ? "yes" : "NO");
  CHECK(api >= VK_MAKE_API_VERSION(0, 1, 2, 0));
  CHECK(p.shaderInt64 && p.bufferDeviceAddress && p.runtimeDescriptorArray);
  CHECK(p.descriptorBindingPartiallyBound && p.descriptorBindingSampledImageUpdateAfterBind &&
        p.descriptorBindingUpdateUnusedWhilePending);
  CHECK(p.shaderSampledImageArrayDynamicIndexing);
  CHECK(p.maxBoundDescriptorSets >= 5);
  CHECK(p.maxPushConstantsSize >= 24);
}

}  // namespace

void RunVulkanDeviceTests() {
  RunTest("vulkan: SDK creates the device for the native renderer", NativeRendererDeviceIsCreated);
}
