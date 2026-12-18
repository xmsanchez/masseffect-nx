// AArch64 assembly fiber switch on Android (bionic has no makecontext/swapcontext).
#include <cmath>
#include <cstdint>
#include <vector>

#include <rex/thread/fiber.h>

#include "test_support.h"

namespace {

using rex::thread::Fiber;

struct PingPong {
  Fiber* main_fiber = nullptr;
  Fiber* worker = nullptr;
  int counter = 0;
};

void PingPongEntry(void* argument) {
  auto* state = static_cast<PingPong*>(argument);
  for (;;) {
    ++state->counter;
    Fiber::SwitchTo(state->main_fiber);
  }
}

void SwitchingPreservesProgress() {
  PingPong state;
  state.main_fiber = Fiber::ConvertCurrentThread();
  CHECK(state.main_fiber != nullptr);
  state.worker = Fiber::Create(128 * 1024, PingPongEntry, &state);
  CHECK(state.worker != nullptr);
  for (int i = 1; i <= 1000; ++i) {
    Fiber::SwitchTo(state.worker);
    CHECK(state.counter == i);
  }
  CHECK(Fiber::Current() == state.main_fiber);
  state.worker->Destroy();
  state.main_fiber->Destroy();
}

// Callee-saved registers (x19-x28, d8-d15) must survive a switch: keep live values across it.
struct RegisterState {
  Fiber* main_fiber = nullptr;
  Fiber* worker = nullptr;
  bool worker_ran = false;
};

void ClobberingEntry(void* argument) {
  auto* state = static_cast<RegisterState*>(argument);
  // Make the compiler use many callee-saved registers on this stack.
  volatile double sink = 0;
  for (int i = 0; i < 64; ++i) {
    sink = sink + std::sqrt(double(i)) * 1.5;
  }
  state->worker_ran = true;
  asm volatile(
      "mov x19, #1\n mov x20, #2\n mov x21, #3\n mov x22, #4\n mov x23, #5\n"
      "mov x24, #6\n mov x25, #7\n mov x26, #8\n mov x27, #9\n mov x28, #10\n"
      "fmov d8, #1.0\n fmov d9, #2.0\n fmov d10, #3.0\n fmov d11, #4.0\n"
      "fmov d12, #5.0\n fmov d13, #6.0\n fmov d14, #7.0\n fmov d15, #8.0\n"
      :
      :
      : "x19", "x20", "x21", "x22", "x23", "x24", "x25", "x26", "x27", "x28", "d8", "d9", "d10",
        "d11", "d12", "d13", "d14", "d15");
  Fiber::SwitchTo(state->main_fiber);
  for (;;) Fiber::SwitchTo(state->main_fiber);
}

void CalleeSavedRegistersSurviveSwitch() {
  RegisterState state;
  state.main_fiber = Fiber::ConvertCurrentThread();
  state.worker = Fiber::Create(128 * 1024, ClobberingEntry, &state);

  uint64_t a = 0x1111111111111111ull, b = 0x2222222222222222ull, c = 0x3333333333333333ull;
  double d = 1234.5678, e = 8765.4321;
  // Pin them into callee-saved registers so the switch has to preserve them.
  register uint64_t r19 asm("x19") = a;
  register uint64_t r20 asm("x20") = b;
  register uint64_t r21 asm("x21") = c;
  register double v8 asm("d8") = d;
  register double v9 asm("d9") = e;
  asm volatile("" : "+r"(r19), "+r"(r20), "+r"(r21), "+w"(v8), "+w"(v9));
  Fiber::SwitchTo(state.worker);
  asm volatile("" : "+r"(r19), "+r"(r20), "+r"(r21), "+w"(v8), "+w"(v9));
  CHECK(state.worker_ran);
  CHECK(r19 == a && r20 == b && r21 == c);
  CHECK(v8 == d && v9 == e);
  state.worker->Destroy();
  state.main_fiber->Destroy();
}

// A fiber with its own stack can recurse deeply without touching the thread stack.
int Recurse(int depth) {
  volatile char padding[256];
  padding[0] = char(depth);
  return depth == 0 ? 0 : Recurse(depth - 1) + int(padding[0] != 0 || true);
}

struct DeepState {
  Fiber* main_fiber = nullptr;
  int result = -1;
};

void DeepEntry(void* argument) {
  auto* state = static_cast<DeepState*>(argument);
  state->result = Recurse(200);  // ~50 KB of stack
  for (;;) Fiber::SwitchTo(state->main_fiber);
}

void FiberStackIsIndependent() {
  DeepState state;
  state.main_fiber = Fiber::ConvertCurrentThread();
  Fiber* worker = Fiber::Create(256 * 1024, DeepEntry, &state);
  Fiber::SwitchTo(worker);
  CHECK(state.result == 200);
  worker->Destroy();
  state.main_fiber->Destroy();
}

void ManyFibersRoundRobin() {
  struct Shared {
    Fiber* main_fiber = nullptr;
    std::vector<int> order;
    int next_id = 0;
  } shared;
  shared.main_fiber = Fiber::ConvertCurrentThread();
  std::vector<Fiber*> fibers;
  for (int i = 0; i < 32; ++i) {
    fibers.push_back(Fiber::Create(64 * 1024,
                                   [](void* argument) {
                                     auto* shared = static_cast<Shared*>(argument);
                                     const int id = shared->next_id++;
                                     for (;;) {
                                       shared->order.push_back(id);
                                       Fiber::SwitchTo(shared->main_fiber);
                                     }
                                   },
                                   &shared));
  }
  for (int round = 0; round < 3; ++round) {
    for (Fiber* fiber : fibers) Fiber::SwitchTo(fiber);
  }
  CHECK(shared.order.size() == 96);
  for (Fiber* fiber : fibers) fiber->Destroy();
  shared.main_fiber->Destroy();
}

}  // namespace

void RunFiberTests() {
  RunTest("fiber: 1000 ping-pong switches", SwitchingPreservesProgress);
  RunTest("fiber: callee-saved registers survive a switch", CalleeSavedRegistersSurviveSwitch);
  RunTest("fiber: separate stack, deep recursion", FiberStackIsIndependent);
  RunTest("fiber: 32 fibers round robin", ManyFibersRoundRobin);
}
