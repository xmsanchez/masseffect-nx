// SIGSEGV based memory watching: a protected page faults, the registered handler unprotects it and the
// access is retried. This is the mechanism physical-memory write watches use.
#include <signal.h>
#include <sys/mman.h>
#include <sys/wait.h>
#include <unistd.h>

#include <atomic>
#include <cstdint>

#include <rex/exception_handler.h>
#include <rex/thread/fiber.h>

#include "test_support.h"

namespace {

struct WatchState {
  void* page = nullptr;
  std::atomic<int> faults{0};
  rex::arch::Exception::AccessViolationOperation operation =
      rex::arch::Exception::AccessViolationOperation::kUnknown;
  uint64_t fault_address = 0;
};

bool UnprotectOnFault(rex::arch::Exception* exception, void* data) {
  auto* state = static_cast<WatchState*>(data);
  if (exception->code() != rex::arch::Exception::Code::kAccessViolation) {
    return false;
  }
  const uint64_t address = exception->fault_address();
  const uint64_t page = reinterpret_cast<uint64_t>(state->page);
  if (address < page || address >= page + 4096) {
    return false;
  }
  state->faults.fetch_add(1);
  state->operation = exception->access_violation_operation();
  state->fault_address = address;
  return mprotect(state->page, 4096, PROT_READ | PROT_WRITE) == 0;
}

void WriteFaultIsHandledAndRetried() {
  WatchState state;
  state.page = mmap(nullptr, 4096, PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  CHECK(state.page != MAP_FAILED);
  rex::arch::ExceptionHandler::Install(UnprotectOnFault, &state);

  *static_cast<volatile uint32_t*>(state.page) = 0xDEADBEEF;  // write to a read-only page

  CHECK(state.faults.load() == 1);
  CHECK(state.operation == rex::arch::Exception::AccessViolationOperation::kWrite);
  CHECK(state.fault_address == reinterpret_cast<uint64_t>(state.page));
  CHECK(*static_cast<volatile uint32_t*>(state.page) == 0xDEADBEEF);  // the store happened after retry
  rex::arch::ExceptionHandler::Uninstall(UnprotectOnFault, &state);
  munmap(state.page, 4096);
}

void ReadFaultIsReportedAsRead() {
  WatchState state;
  state.page = mmap(nullptr, 4096, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  CHECK(state.page != MAP_FAILED);
  rex::arch::ExceptionHandler::Install(UnprotectOnFault, &state);

  volatile uint32_t value = *static_cast<volatile uint32_t*>(state.page);
  (void)value;

  CHECK(state.faults.load() == 1);
  CHECK(state.operation == rex::arch::Exception::AccessViolationOperation::kRead);
  rex::arch::ExceptionHandler::Uninstall(UnprotectOnFault, &state);
  munmap(state.page, 4096);
}

void RepeatedFaultsKeepWorking() {
  WatchState state;
  rex::arch::ExceptionHandler::Install(UnprotectOnFault, &state);
  for (int i = 0; i < 100; ++i) {
    state.page = mmap(nullptr, 4096, PROT_NONE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    *static_cast<volatile uint8_t*>(state.page) = uint8_t(i);
    CHECK(*static_cast<volatile uint8_t*>(state.page) == uint8_t(i));
    munmap(state.page, 4096);
  }
  CHECK(state.faults.load() == 100);
  rex::arch::ExceptionHandler::Uninstall(UnprotectOnFault, &state);
}

bool DeclineEverything(rex::arch::Exception*, void*) {
  return false;
}

void PreviousOwnerHandler(int, siginfo_t*, void*) {
  _exit(42);
}

// A fault no registered handler claims must reach whoever owned SIGSEGV before (on Android ART and
// debuggerd). Before the fix the handler returned, the instruction re-faulted, and the process spun.
void UnclaimedFaultReachesPreviousHandler() {
  const pid_t child = fork();
  CHECK(child >= 0);
  if (child == 0) {
    struct sigaction previous = {};
    previous.sa_sigaction = PreviousOwnerHandler;
    previous.sa_flags = SA_SIGINFO;
    sigaction(SIGSEGV, &previous, nullptr);
    rex::arch::ExceptionHandler::Install(DeclineEverything, nullptr);
    alarm(5);  // spinning forever is the failure mode
    *static_cast<volatile int*>(nullptr) = 1;
    _exit(1);
  }
  int status = 0;
  CHECK(waitpid(child, &status, 0) == child);
  CHECK(WIFEXITED(status) && WEXITSTATUS(status) == 42);
}

struct FiberFaultState {
  WatchState watch;
  rex::thread::Fiber* main_fiber = nullptr;
  bool completed = false;
};

void FaultingFiberEntry(void* argument) {
  auto* state = static_cast<FiberFaultState*>(argument);
  *static_cast<volatile uint32_t*>(state->watch.page) = 0x600DF00D;  // faults on the fiber's own stack
  state->completed = true;
  for (;;) rex::thread::Fiber::SwitchTo(state->main_fiber);
}

// Guest code runs on fibers, so the handler must work with the fiber's stack pointer.
void FaultOnFiberStackIsHandled() {
  FiberFaultState state;
  state.watch.page = mmap(nullptr, 4096, PROT_READ, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
  rex::arch::ExceptionHandler::Install(UnprotectOnFault, &state.watch);
  state.main_fiber = rex::thread::Fiber::ConvertCurrentThread();
  auto* worker = rex::thread::Fiber::Create(64 * 1024, FaultingFiberEntry, &state);
  rex::thread::Fiber::SwitchTo(worker);
  CHECK(state.completed);
  CHECK(state.watch.faults.load() == 1);
  CHECK(*static_cast<volatile uint32_t*>(state.watch.page) == 0x600DF00D);
  worker->Destroy();
  state.main_fiber->Destroy();
  rex::arch::ExceptionHandler::Uninstall(UnprotectOnFault, &state.watch);
  munmap(state.watch.page, 4096);
}

}  // namespace

void RunFaultHandlingTests() {
  RunTest("fault: write to read-only page is handled and retried", WriteFaultIsHandledAndRetried);
  RunTest("fault: read of PROT_NONE page reports a read", ReadFaultIsReportedAsRead);
  RunTest("fault: 100 consecutive faults", RepeatedFaultsKeepWorking);
  RunTest("fault: fault on a fiber stack is handled", FaultOnFiberStackIsHandled);
  RunTest("fault: unclaimed fault reaches the previous handler", UnclaimedFaultReachesPreviousHandler);
}
