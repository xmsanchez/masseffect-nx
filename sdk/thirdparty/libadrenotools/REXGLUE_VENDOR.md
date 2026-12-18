# Vendored: libadrenotools

- Source: https://github.com/bylaws/libadrenotools, commit 8fae8ce254dfc1344527e05301e43f37dea2df80 (2024-09-10), BSD-2-Clause (LICENSE).
- Submodule lib/linkernsbypass: https://github.com/bylaws/liblinkernsbypass, commit aa3975893d83ef1bc84c321ec60c65fbf1287887 (BSD-2-Clause).
- Unmodified. Built for Android only (sdk/thirdparty/CMakeLists.txt): the static `adrenotools` library is linked into rexui; the
  four hook libraries (libhook_impl, libmain_hook, libfile_redirect_hook, libgsl_alloc_hook) are shared and packaged by Gradle.
- Used by sdk/src/ui/vulkan/vulkan_instance.cpp to load a user-imported Vulkan driver (Turnip). See PORTING_ANDROID.md.
