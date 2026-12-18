#pragma once
// Android frame generation (LSFG 3.1 through Bloodframe, sdk/thirdparty/bloodframe). For every real frame the
// presenter hands over, it can make the frame between it and the previous one, so a game capped at 30 FPS
// is shown at 60 on a 60 Hz panel. The shaders come from the player's own Lossless.dll (framegen_lsfg_dll).
//
// Bloodframe runs on its own VkDevice (same GPU and driver); images are shared as AHardwareBuffers, handed
// over with VK_QUEUE_FAMILY_EXTERNAL ownership transfers in VK_IMAGE_LAYOUT_GENERAL. Everything here is
// synchronized on the CPU (fences and sync-file polls): simple, and the copies are a few hundred microseconds.

#include <array>
#include <cstdint>
#include <memory>
#include <string>

#include <rex/ui/vulkan/api.h>

struct AHardwareBuffer;

namespace rex::ui::vulkan {

class VulkanDevice;

class FrameGenerator {
 public:
  // Null when frame generation is off (no framegen_lsfg_dll), not possible on this device or failed to start;
  // the reason is logged.
  static std::unique_ptr<FrameGenerator> Create(const VulkanDevice* vulkan_device);
  ~FrameGenerator();

  FrameGenerator(const FrameGenerator&) = delete;
  FrameGenerator& operator=(const FrameGenerator&) = delete;

  // Gives Bloodframe the game's new frame `source` (the presenter's guest output format and internal layout,
  // left as it was) and, when it made the frame between the previous one and this, writes it into
  // `destination` (same format and extent, any previous content discarded, left in the guest output internal
  // layout). Returns false when no frame was generated: the first frame after (re)creating the context, or a
  // failure, which also turns frame generation off for the rest of the session (failed()).
  bool Generate(VkImage source, VkImage destination, VkExtent2D extent);

  bool failed() const { return failed_; }

  // The overlay's counter of generated frames that reached a present (RexPerfGeneratedFrames).
  static void CountPresentedGeneratedFrame();
  // The in-game menu paused frame generation (RexFrameGenerationSetPaused): present real frames alone.
  static bool Paused();
  // After a pause: the next frame only primes the history, so nothing is generated against a stale frame.
  void RestartHistory() { first_present_ = true; }

 private:
  struct SharedImage {
    AHardwareBuffer* buffer = nullptr;
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory memory = VK_NULL_HANDLE;
    // Inputs only: written by us before; until then the first barrier starts from UNDEFINED.
    bool initialized = false;
  };
  struct Api;

  explicit FrameGenerator(const VulkanDevice* vulkan_device);
  bool Initialize();
  bool EnsureContext(VkExtent2D extent);
  void DestroyContext();
  bool CreateSharedImage(SharedImage& shared, uint64_t usage, VkExtent2D extent);
  void DestroySharedImage(SharedImage& shared);
  bool CopyIntoInput(VkImage source, SharedImage& input, VkExtent2D extent);
  bool CopyFromOutput(SharedImage& output, VkImage destination, VkExtent2D extent);
  bool Submit();
  bool Fail(const std::string& message);

  const VulkanDevice* vulkan_device_;
  std::unique_ptr<Api> api_;
  uint64_t input_usage_ = 0;
  uint64_t output_usage_ = 0;

  VkCommandPool command_pool_ = VK_NULL_HANDLE;
  VkCommandBuffer command_buffer_ = VK_NULL_HANDLE;
  VkFence fence_ = VK_NULL_HANDLE;

  int context_ = -1;
  VkExtent2D context_extent_ = {};
  std::array<SharedImage, 2> inputs_;
  SharedImage output_;
  uint32_t next_input_ = 0;
  // The first present after (re)creating the context only primes the history (count 0).
  bool first_present_ = true;
  bool failed_ = false;
};

}  // namespace rex::ui::vulkan
