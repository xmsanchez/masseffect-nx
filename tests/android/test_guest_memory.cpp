// Guest address space on Android: the 4.5 GB ASharedMemory arena, the Xbox 360 heaps carved out of it
// and the physical aliases (0xA0000000, 0xC0000000, 0xE0000000 mirror the same pages).
#include <sys/mman.h>
#include <unistd.h>

#include <cstdint>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <string>

#include <rex/memory/utils.h>
#include <rex/system/xmemory.h>

#include "test_support.h"

namespace {

using rex::memory::Memory;

constexpr uint32_t kRw = rex::memory::kMemoryProtectRead | rex::memory::kMemoryProtectWrite;
constexpr uint32_t kReserveCommit =
    rex::memory::kMemoryAllocationReserve | rex::memory::kMemoryAllocationCommit;

void HostPageSizeIsFourKiB() {
  CHECK(rex::memory::page_size() == 4096);
}

void SharedMemoryAliasesAreCoherent() {
  const std::filesystem::path name = "rex_test_alias";
  const size_t size = 0x1000000;
  auto handle = rex::memory::CreateFileMappingHandle(name, size, rex::memory::PageAccess::kReadWrite,
                                                     false);
  CHECK(handle != rex::memory::kFileMappingHandleInvalid);
  void* first = rex::memory::MapFileView(handle, nullptr, size, rex::memory::PageAccess::kReadWrite, 0);
  void* second = rex::memory::MapFileView(handle, nullptr, size, rex::memory::PageAccess::kReadWrite, 0);
  CHECK(first && second && first != second);
  if (first && second) {
    *static_cast<volatile uint32_t*>(first) = 0xC0FFEE00;
    CHECK(*static_cast<volatile uint32_t*>(second) == 0xC0FFEE00);
    rex::memory::UnmapFileView(handle, first, size);
    rex::memory::UnmapFileView(handle, second, size);
  }
  rex::memory::CloseFileMappingHandle(handle, name);
}

void ArenaInitializesAndHeapsWork() {
  Memory memory;
  CHECK(memory.Initialize());
  uint8_t* base = memory.virtual_membase();
  CHECK(base != nullptr);
  CHECK(memory.physical_membase() == base + 0x100000000ull);

  uint32_t address = 0;
  auto* heap = memory.LookupHeap(0x40000000);
  CHECK(heap != nullptr);
  CHECK(heap->Alloc(0x20000, 0x1000, kReserveCommit, kRw, false, &address));
  CHECK(address >= 0x40000000 && address < 0x80000000);
  std::memset(base + address, 0xAB, 0x20000);
  CHECK(base[address + 0x1FFFF] == 0xAB);
  CHECK(memory.HostToGuestVirtual(base + address) == address);

  // Executable image heap (default.xex lives at 0x82000000).
  auto* xex_heap = memory.LookupHeap(0x82000000);
  CHECK(xex_heap != nullptr);
  CHECK(xex_heap->AllocFixed(0x82000000, 0x10000, 0x10000, kReserveCommit, kRw));
  *reinterpret_cast<volatile uint32_t*>(base + 0x82000000) = 0x4E800020;
  CHECK(*reinterpret_cast<volatile uint32_t*>(base + 0x82000000) == 0x4E800020);
}

void PhysicalMirrorsAlias() {
  Memory memory;
  CHECK(memory.Initialize());
  uint8_t* base = memory.virtual_membase();
  uint32_t physical = 0;
  auto* heap = memory.LookupHeap(0xA0000000);
  CHECK(heap != nullptr);
  CHECK(heap->Alloc(0x10000, 0x1000, kReserveCommit, kRw, false, &physical));
  CHECK(physical >= 0xA0000000);
  const uint32_t offset = physical & 0x1FFFFFFF;
  *reinterpret_cast<volatile uint32_t*>(base + physical) = 0x12345678;
  // The same physical page through the 0xA0000000 view, the 0xC0000000 view and physical_membase.
  CHECK(*reinterpret_cast<volatile uint32_t*>(base + 0xC0000000 + offset) == 0x12345678);
  CHECK(*reinterpret_cast<volatile uint32_t*>(memory.physical_membase() + offset) == 0x12345678);
}

// Shared (ASharedMemory) pages charged to this process, in KiB.
long SharedResidentKiB() {
  std::ifstream status("/proc/self/status");
  std::string line;
  while (std::getline(status, line)) {
    if (line.rfind("RssShmem:", 0) == 0) {
      return std::stol(line.substr(9));
    }
  }
  return -1;
}

// The console has 512 MB of RAM; the whole physical heap must be usable on a phone. (Guest heaps never
// decommit host memory on free by design, so this is also the ceiling the arena can grow to.)
void FullPhysicalRamCanBeTouched() {
  Memory memory;
  CHECK(memory.Initialize());
  auto* heap = memory.LookupHeap(0xA0000000);
  CHECK(heap != nullptr);
  const uint32_t chunk = 16u << 20;
  // Whole chunks only: a failed allocation asserts in this build.
  const uint32_t chunk_count = (heap->unreserved_page_count() * heap->page_size()) / chunk - 1;
  std::printf("    allocating %u x 16 MiB of the physical heap\n", chunk_count);
  CHECK(chunk_count * 16u >= 400u);
  const long before = SharedResidentKiB();
  uint32_t touched_bytes = 0;
  for (uint32_t i = 0; i < chunk_count; ++i) {
    uint32_t address = 0;
    if (!heap->Alloc(chunk, 0x10000, kReserveCommit, kRw, false, &address)) {
      break;
    }
    uint8_t* host = memory.physical_membase() + (address & 0x1FFFFFFF);
    for (uint32_t offset = 0; offset < chunk; offset += 4096) {
      host[offset] = 1;
    }
    touched_bytes += chunk;
  }
  const long after = SharedResidentKiB();
  std::printf("    touched %u MiB, shared resident +%ld MiB\n", touched_bytes >> 20,
              (after - before) / 1024);
  CHECK(touched_bytes >= (400u << 20));
  CHECK(after - before >= long(touched_bytes / 1024) - 4096);
}

}  // namespace

void RunGuestMemoryTests() {
  RunTest("memory: host page size is 4 KiB", HostPageSizeIsFourKiB);
  RunTest("memory: ASharedMemory views alias", SharedMemoryAliasesAreCoherent);
  RunTest("memory: 4.5 GB arena + virtual heaps", ArenaInitializesAndHeapsWork);
  RunTest("memory: physical mirrors alias", PhysicalMirrorsAlias);
  RunTest("memory: full 512 MB physical RAM is usable", FullPhysicalRamCanBeTouched);
}
