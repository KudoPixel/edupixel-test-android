# EduPixel Native Android SDK

**Integration guide and C ABI reference — Build 17**

| Property | Value |
|---|---|
| Product | EduPixel |
| Native library | `libedupixel.so` |
| Native API version | 1 |
| Release | Experimental Android build 17 |
| Release date | 2026-11-28 |
| Release tag | `android-46141074398-1` |
| Target architecture | Android ARM64 (`arm64-v8a`, AArch64) |
| Minimum build API | Android API 32 (Android 12L / 12.1) |
| Toolchain | Android NDK r28c (13676358), GraalVM Native Image |
| Archive | `edupixel-android-arm64.tar.gz` |
| Source revision | `8b58e2c95b1fd7e44277ae66d146fa187319a4f8` |

This document specifies the binary integration contract for application developers. No access to the EduPixel Java sources, Gradle project, or GraalVM build toolchain is necessary to write a consumer application. The release archive, its headers and a standard Android NDK toolchain are the integration inputs.

The native C ABI exposes server lifecycle and status functions. The application functionality is delivered through the embedded web interface and HTTP API, not individual native CRUD functions.

## Contents

1. [Architecture](#1-architecture)
2. [Requirements and release contents](#2-requirements-and-release-contents)
3. [Installation and directory layout](#3-installation-and-directory-layout)
4. [Native ABI reference](#4-native-abi-reference)
5. [GraalVM isolate lifecycle and threading](#5-graalvm-isolate-lifecycle-and-threading)
6. [Minimal C consumer](#6-minimal-c-consumer)
7. [Android Kotlin and JNI integration](#7-android-kotlin-and-jni-integration)
8. [HTTP service and authentication](#8-http-service-and-authentication)
9. [Data, security and upgrades](#9-data-security-and-upgrades)
10. [Troubleshooting and build-specific limitations](#10-troubleshooting-and-build-specific-limitations)
11. [Integration acceptance checklist](#11-integration-acceptance-checklist)
12. [Release identity and references](#12-release-identity-and-references)

## 1. Architecture

```text
Android application (Kotlin / Java)
    |
    +-- JNI adapter (application-owned, C/C++)
    |       |
    |       +-- libedupixel.so (GraalVM Native Image)
    |               |
    |               +-- GraalVM isolate + embedded HTTP server
    |               +-- SQLite database and student photo storage
    |               +-- filesystem directory containing public web assets
    |
    +-- Android WebView or HTTP client
            |
            +-- http://127.0.0.1:<actual-port>/
```

* The binary runs **in the host application's process**, not as a separate APK or standalone executable.
* It contains a compiled Java application and a Native Image runtime. Do not install a separate desktop JVM to invoke the C entry points.
* The host owns process lifetime, isolate lifetime, storage, Android permissions, presentation and error reporting.
* The library owns HTTP request handling, application authentication, database initialization, and server-side data processing.
* An Android WebView can display the supplied application directly; a bespoke client can communicate with the HTTP service.
* In embedded mode the server binds to IPv4 loopback `127.0.0.1`; it does not advertise mDNS or listen on the LAN, irrespective of the saved standalone-server network settings.
* The server uses a fixed pool of four request-processing threads. It is not a separate Android service.

## 2. Requirements and release contents

### 2.1 Target environment

* A 64-bit Android device or ARM64 Android emulator exposing `arm64-v8a`.
* Android API level 32 or later is the integration baseline. Set the Android app's `minSdk = 32`. API 32 is the NDK target recorded in the actual ELF; it is not the app's `targetSdk`. Choose the latter according to the host app's distribution requirements.
* Android Studio, an Android NDK (r28c is the build's toolchain), CMake and a Kotlin/Java Android application for managed-language integration.
* An Android system WebView if displaying the included UI.
* Private, writable application storage; enough disk space for the database, assets, photos and logs.
* No root privileges or broad external-storage permission are required for the example layout.

The build is not an ARMv7, x86, x86-64, GNU/Linux, Windows or iOS distribution. Do not run it under a 32-bit Android process. The binary compatibility baseline is API 32; successful operation on a particular device also depends on the runtime dependencies described in section 10.

### 2.2 Archive inventory

Extract the complete release asset:

```sh
tar -xzf edupixel-android-arm64.tar.gz
sha256sum -c SHA256SUMS
```

| File or directory | Purpose | Android integration |
|---|---|---|
| `arm64-v8a/libedupixel.so` | Main AArch64/Bionic native library (~25 MiB unpacked) | Package in APK |
| `arm64-v8a/libedupixel.h` | Six exported EduPixel functions | Compile-time header |
| `arm64-v8a/graal_isolate.h` | Native Image isolate management API | Compile-time header |
| `arm64-v8a/libedupixel_dynamic.h` | Function-pointer declarations for runtime symbol loading | Optional compile-time header |
| `arm64-v8a/graal_isolate_dynamic.h` | Function-pointer declarations for isolate management | Optional compile-time header |
| `public/` | 31 web assets: pages, scripts, CSS, report templates, fonts, icons and license notices | Package and extract to filesystem |
| `source-versions.txt` | Build provenance | Reference |
| `SHA256SUMS` | Per-file SHA-256 manifest | Verify prior to packaging |
| `libawt.so`, `libawt_headless.so`, `libawt_xawt.so`, `libfontmanager.so`, `libjavajpeg.so`, `liblcms.so` (under `arm64-v8a/`) | Auxiliary desktop JDK libraries included in this build | **Do not package as ARM64 Android libraries**; actual ELF architecture is x86-64 and dependencies include GNU/Linux libraries |

Preserve the supplied asset licenses and notices. The archive is not an Android AAR: the consuming project supplies its own app manifest, JNI bridge and lifecycle.

### 2.3 Native linking

Direct ELF dependencies of `libedupixel.so` are Android system libraries:

```text
libz.so
libdl.so
libc.so
```

These are direct link dependencies, not an exhaustive list of libraries that application code may load at runtime. In particular, SQLite JDBC and Java image processing are separate runtime concerns (section 10).

The main binary has no DT_SONAME entry in this release. When linking a JNI adapter, make sure the adapter's DT_NEEDED entry is `libedupixel.so`, not an absolute build-machine path. Use the CMake configuration in section 7.

## 3. Installation and directory layout

Keep web assets and durable user data separate. A recommended runtime layout under Android's `Context.filesDir` is:

```text
files/
  edupixel-data/
    school.db                 # created by the library
    school.db-wal             # may exist while database is open
    school.db-shm             # may exist while database is open
    data/
      student-photos/
        <student-id>.jpg
  edupixel-ui/
    build17/
      public/
        index.html
        login.html
        workspace.js
        workspace.css
        theme.css
        icons/
        reports/
        transcript/
        ...
```

Pass the absolute path of `edupixel-data` as the first directory argument and the absolute path of `edupixel-ui/build17/public` as the second.

Important:

* Pass the **directory containing index.html**, not the parent of that directory, and not the HTML filename itself.
* An APK asset is not an ordinary file. A string such as `file:///android_asset/edupixel/public/` is not a filesystem directory. Copy the packaged asset tree to application storage before calling start.
* The library creates the data directory if necessary and checks write access; the UI directory must already exist and contain a regular `index.html` file.
* Keep the complete web asset tree from the same release. Copying only `index.html` will not produce a functional UI.
* Use stable storage, not a cache directory, for the database. The library opens and initializes the SQLite database before the HTTP server starts.
* Use UTF-8, NUL-terminated native strings for paths. Relative paths are resolved against the native process working directory; absolute paths are recommended.

## 4. Native ABI reference

Include the distributed header:

```c
#include "libedupixel.h"
```

The exact declarations from Build 17 are:

```c
int edupixel_start(graal_isolatethread_t*, char*, char*, int);
int edupixel_stop(graal_isolatethread_t*);
int edupixel_is_running(graal_isolatethread_t*);
int edupixel_get_port(graal_isolatethread_t*);
int edupixel_api_version(graal_isolatethread_t*);
int edupixel_get_last_error(graal_isolatethread_t*, char*, int);
```

All six functions have C linkage and are exported by the ELF. Android AArch64 uses a 32-bit C `int` and 64-bit pointers. Always use the actual header, especially for the opaque isolate and thread types.

Every first argument is a valid GraalVM isolate-thread handle belonging to the **calling native thread**, not a JNI environment pointer or an Android thread ID.

### 4.1 edupixel_start

```c
int edupixel_start(graal_isolatethread_t *thread,
                   char *data_directory,
                   char *assets_directory,
                   int requested_port);
```

| Parameter | Contract |
|---|---|
| `thread` | Attached thread in a live isolate |
| `data_directory` | Non-null pointer to a NUL-terminated UTF-8 writable data directory |
| `assets_directory` | Non-null pointer to a NUL-terminated UTF-8 directory containing `index.html` |
| `requested_port` | Integer 0–65535; zero requests an OS-assigned available port |

**Return:** actual positive TCP port on success; `-1` on a caught failure. This is not a boolean or a generic zero-success status.

**Behavior:** validates paths and port range, creates/checks writable storage, configures SQLite and student photo storage, initializes the database and settings, creates the loopback HTTP server and starts it. The returned port can immediately be used to construct the local URL.

Starting a second time while the server is already running returns `-1`. Stop the first server before restarting. A fixed port can fail if another process has bound it; use zero for ordinary embedded applications.

The path buffers are consumed synchronously and converted to Java strings; the caller owns those buffers and may release them after the function returns.

### 4.2 edupixel_stop

```c
int edupixel_stop(graal_isolatethread_t *thread);
```

Returns `0` on success, including when already stopped; returns `-1` on a caught failure. Stops the HTTP listener, shuts down request processing, waits for the executor to terminate, resets authentication sessions and clears running state.

Shutdown can block: call it off the Android UI thread. Do not destroy the isolate before stopping the server. A stop failure should be diagnosed before proceeding to teardown.

### 4.3 edupixel_is_running

```c
int edupixel_is_running(graal_isolatethread_t *thread);
```

Returns `1` if the isolate's server is running; otherwise `0`. It describes lifecycle state, not end-to-end availability or database integrity. Use the HTTP health endpoint to check service reachability.

### 4.4 edupixel_get_port

```c
int edupixel_get_port(graal_isolatethread_t *thread);
```

Returns the bound TCP port while running; returns `0` when stopped. A successful start with requested port zero still returns a nonzero actual port.

### 4.5 edupixel_api_version

```c
int edupixel_api_version(graal_isolatethread_t *thread);
```

Returns `1` for this release. An application should compare this value with the ABI version it expects before starting the service. The API version does not encode build number, Android API level, or database schema version.

### 4.6 edupixel_get_last_error

```c
int edupixel_get_last_error(graal_isolatethread_t *thread,
                            char *buffer,
                            int capacity);
```

Returns the number of bytes required to store the UTF-8 error message **including the terminal NUL**. With an empty error, the required size is 1.

* First call with `NULL, 0` to determine the required size.
* Allocate that exact size (or larger), then call again.
* If the buffer is null or its capacity is insufficient, no bytes are written; the function still reports the required size.
* If it fits, the function copies the complete UTF-8 message and NUL terminator. It never writes a partial message.
* The message is initially empty and is cleared by a successful start or stop. Status getters do not clear it.
* This is isolate-level last-error state, not a per-thread error queue. Serialize lifecycle calls and error reads.
* The diagnostic may contain a Java exception class and a localized message. Treat it as human-readable text, not as a stable parseable error code.

```c
int n = edupixel_get_last_error(thread, NULL, 0);
if (n > 0) {
    char *message = malloc((size_t)n);
    if (message) {
        int required = edupixel_get_last_error(thread, message, n);
        if (required <= n) fprintf(stderr, "%s\n", message);
        free(message);
    }
}
```

Failures to load the ELF or create an isolate occur before the EduPixel error API is usable; handle the platform's dynamic-loader diagnostics and GraalVM return codes independently. A native fatal error is not necessarily recoverable as an EduPixel `-1`.

## 5. GraalVM isolate lifecycle and threading

The supplied `graal_isolate.h` defines these exported lifecycle operations:

| Function | Purpose |
|---|---|
| `graal_create_isolate(params, &isolate, &thread)` | Create a runtime isolate and attach the current thread |
| `graal_attach_thread(isolate, &thread)` | Attach another current native thread to an existing isolate |
| `graal_get_current_thread(isolate)` | Look up the current thread's attachment |
| `graal_get_isolate(thread)` | Get the isolate owning a thread handle |
| `graal_detach_thread(thread)` | Detach that thread after native calls are finished |
| `graal_tear_down_isolate(thread)` | Tear down a live isolate using an attached thread |
| `graal_detach_all_threads_and_tear_down_isolate(thread)` | Specialized GraalVM teardown operation; avoid as routine application shutdown |

The create, attach, detach and teardown functions return 0 for success and nonzero for failure. Consult the generated header for exact signatures and constraints. Do not use an unsuccessful output handle.

Recommended sequence:

```text
Create isolate (once, on dedicated worker)
  -> Verify ABI version == 1
  -> Start(data_dir, public_dir, 0)
  -> Obtain actual port
  -> Check HTTP health
  -> Use WebView / HTTP client
  -> Stop (wait for requests to finish)
  -> Tear down isolate (same attached worker)
```

Use one long-lived host worker and one isolate for each application instance. The same worker may stop and restart the server in the retained isolate. Do not share `graal_isolatethread_t*` across OS threads. If a separate worker must call the C ABI, it must attach itself, use its own handle, and detach before isolate destruction. Join or detach other host threads before teardown.

The library's Java server threads are distinct from host-JNI callers. HTTP clients do **not** need GraalVM thread attachment. Do not create competing isolates against the same data directory; coordinate lifecycle and storage ownership in the host app.

## 6. Minimal C consumer

This example is a native host program for Android AArch64, not for desktop Linux. All calls occur on one native thread. It demonstrates the ABI without JNI.

```c
#include <stdio.h>
#include <stdlib.h>
#include "libedupixel.h"

static void print_error(graal_isolatethread_t *thread) {
    int n = edupixel_get_last_error(thread, NULL, 0);
    if (n <= 0) return;
    char *buf = malloc((size_t)n);
    if (!buf) return;
    if (edupixel_get_last_error(thread, buf, n) <= n)
        fprintf(stderr, "%s\n", buf);
    free(buf);
}

int main(int argc, char **argv) {
    if (argc != 3) {
        fprintf(stderr, "usage: %s DATA_DIR PUBLIC_DIR\n", argv[0]);
        return 2;
    }

    graal_isolate_t *isolate = NULL;
    graal_isolatethread_t *thread = NULL;
    int rc = graal_create_isolate(NULL, &isolate, &thread);
    if (rc != 0) {
        fprintf(stderr, "isolate creation failed: %d\n", rc);
        return 1;
    }
    if (edupixel_api_version(thread) != 1) {
        fprintf(stderr, "unsupported ABI version\n");
        graal_tear_down_isolate(thread);
        return 1;
    }

    int port = edupixel_start(thread, argv[1], argv[2], 0);
    if (port <= 0) {
        print_error(thread);
        if (edupixel_is_running(thread) && edupixel_stop(thread) != 0) {
            print_error(thread);
            return 1;
        }
        graal_tear_down_isolate(thread);
        return 1;
    }

    printf("EduPixel: http://127.0.0.1:%d/\n", port);
    printf("Press Enter to stop.\n");
    fflush(stdout);
    (void)getchar();

    if (edupixel_stop(thread) != 0) {
        print_error(thread);
        return 1;
    }

    return graal_tear_down_isolate(thread) == 0 ? 0 : 1;
}
```

Example cross-compilation on Linux with the Android NDK and the extracted release in the working directory:

```sh
NDK="$ANDROID_NDK_HOME"
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android32-clang"
"$CC" -Iarm64-v8a demo.c -Larm64-v8a -ledupixel -o edupixel-demo
```

For a native executable test, place the executable and library in an Android-accessible executable directory, ensure the Android linker can find the library (e.g. set `LD_LIBRARY_PATH` for an adb shell test), and pass actual absolute device paths. A shell test is not equivalent to testing an ordinary Android APK sandbox.

## 7. Android Kotlin and JNI integration

This reference adapter shows how to consume the library in a conventional Android application using CMake and JNI. It does not require changing or recompiling the EduPixel library.

### 7.1 Project files

Start with an Android Studio application using package `com.example.edupixel`. Merge the following files into its app module.

```text
app/
  build.gradle.kts
  proguard-rules.pro
  src/main/
    AndroidManifest.xml
    assets/edupixel/public/       # copy complete public/ directory here
    res/xml/network_security_config.xml
    cpp/
      CMakeLists.txt
      bridge.cpp
      include/
        libedupixel.h
        graal_isolate.h
      prebuilt/arm64-v8a/
        libedupixel.so
    java/com/example/edupixel/
      NativeBridge.kt
      EduPixelRuntime.kt
      MainActivity.kt
```

Keep imported CMake libraries outside `src/main/jniLibs` in this layout. Modern Android Gradle Plugin packages linked imported targets automatically. Do not package the same library twice.

### 7.2 Gradle configuration

Add or merge into `app/build.gradle.kts`; keep the existing plugin declarations, compile SDK, target SDK and dependency configuration:

```kotlin
android {
    namespace = "com.example.edupixel"
    ndkVersion = "28.2.13676358"
    defaultConfig {
        minSdk = 32
        ndk {
            abiFilters += "arm64-v8a"
        }
    }
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }
}
```

The host app may choose a compatible NDK version; matching r28c is a reproducible starting point.

### 7.3 CMakeLists.txt

```cmake
cmake_minimum_required(VERSION 3.22.1)
project(edupixel_host LANGUAGES CXX)

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "EduPixel Build 17 requires arm64-v8a")
endif()

add_library(edupixel SHARED IMPORTED)
set_target_properties(edupixel PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_LIST_DIR}/prebuilt/${ANDROID_ABI}/libedupixel.so"
    IMPORTED_NO_SONAME TRUE
)

add_library(edupixel_bridge SHARED bridge.cpp)
target_compile_features(edupixel_bridge PRIVATE cxx_std_17)
target_include_directories(edupixel_bridge PRIVATE
    "${CMAKE_CURRENT_LIST_DIR}/include"
)
target_link_libraries(edupixel_bridge PRIVATE edupixel)
```

After the APK is built, inspect it with APK Analyzer. Both `lib/arm64-v8a/libedupixel.so` and `lib/arm64-v8a/libedupixel_bridge.so` must be present, along with any C++ runtime dependency selected by the bridge toolchain. Check the bridge's ELF DT_NEEDED entries using NDK `llvm-readelf -d`.

### 7.4 bridge.cpp

This bridge retains one isolate between starts and stops; it must only be called from the dedicated runtime worker. It keeps native diagnostic bytes in a caller-visible UTF-8 buffer and uses ordinary UTF-8 rather than JNI modified UTF-8 for paths.

```cpp
#include <jni.h>
#include <algorithm>
#include <string>
#include <thread>
#include <vector>
#include "libedupixel.h"

namespace {
graal_isolate_t* isolate = nullptr;
graal_isolatethread_t* thread = nullptr;
std::thread::id owner;
std::string error;

bool on_owner() {
    return !thread || owner == std::this_thread::get_id();
}

bool path_bytes(JNIEnv* env, jbyteArray input, std::vector<char>& out) {
    if (!input) return false;
    const jsize n = env->GetArrayLength(input);
    if (n <= 0) return false;
    out.resize(static_cast<size_t>(n) + 1);
    env->GetByteArrayRegion(input, 0, n,
                            reinterpret_cast<jbyte*>(out.data()));
    if (env->ExceptionCheck()) return false;
    if (std::find(out.begin(), out.begin() + n, '\0') != out.begin() + n)
        return false;
    out[n] = '\0';
    return true;
}

void capture_error() {
    int n = edupixel_get_last_error(thread, nullptr, 0);
    if (n <= 0) {
        error = "Unable to read native error";
        return;
    }
    std::vector<char> buf(static_cast<size_t>(n));
    if (edupixel_get_last_error(thread, buf.data(), n) <= n)
        error.assign(buf.data(), static_cast<size_t>(n - 1));
    else
        error = "Native error changed during retrieval";
}

bool create_isolate() {
    if (thread) return true;
    int rc = graal_create_isolate(nullptr, &isolate, &thread);
    if (rc != 0) {
        isolate = nullptr;
        thread = nullptr;
        error = "graal_create_isolate failed: " + std::to_string(rc);
        return false;
    }
    owner = std::this_thread::get_id();
    return true;
}
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativeStart(
    JNIEnv* env, jobject, jbyteArray data, jbyteArray assets, jint port) {
    if (!on_owner()) return -1;
    std::vector<char> d, a;
    if (!path_bytes(env, data, d) || !path_bytes(env, assets, a)) {
        error = "Invalid UTF-8 path buffer";
        return -1;
    }
    if (port < 0 || port > 65535) {
        error = "Invalid requested port";
        return -1;
    }
    if (!create_isolate()) return -1;
    if (edupixel_api_version(thread) != 1) {
        error = "Unsupported EduPixel ABI";
        return -1;
    }
    int p = edupixel_start(thread, d.data(), a.data(), port);
    if (p <= 0) capture_error();
    else error.clear();
    return p;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativeStop(JNIEnv*, jobject) {
    if (!on_owner()) return -1;
    if (!thread) { error.clear(); return 0; }
    int rc = edupixel_stop(thread);
    if (rc != 0) capture_error();
    else error.clear();
    return rc;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativePort(JNIEnv*, jobject) {
    return on_owner() && thread ? edupixel_get_port(thread) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativeRunning(JNIEnv*, jobject) {
    return on_owner() && thread ? edupixel_is_running(thread) : 0;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativeVersion(JNIEnv*, jobject) {
    return on_owner() && thread ? edupixel_api_version(thread) : 0;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_example_edupixel_NativeBridge_nativeError(JNIEnv* env, jobject) {
    if (!on_owner()) return nullptr;
    jsize size = static_cast<jsize>(error.size());
    jbyteArray result = env->NewByteArray(size);
    if (result && size > 0)
        env->SetByteArrayRegion(result, 0, size,
            reinterpret_cast<const jbyte*>(error.data()));
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_edupixel_NativeBridge_nativeClose(JNIEnv*, jobject) {
    if (!on_owner()) return -1;
    if (!thread) return 0;
    if (edupixel_stop(thread) != 0) {
        capture_error();
        return -1;
    }
    int rc = graal_tear_down_isolate(thread);
    if (rc != 0) {
        error = "graal_tear_down_isolate failed: " + std::to_string(rc);
        return -1;
    }
    thread = nullptr;
    isolate = nullptr;
    owner = {};
    error.clear();
    return 0;
}
```

The adapter's error state is separate from the library's error state and its extra functions are not part of the distributed EduPixel ABI. Treat a failed isolate teardown as a terminal runtime failure; do not reuse potentially invalid handles. The sample assumes serialized calls; it is not a thread-safe public JNI API.

### 7.5 NativeBridge.kt

```kotlin
package com.example.edupixel

internal object NativeBridge {
    init {
        System.loadLibrary("edupixel")
        System.loadLibrary("edupixel_bridge")
    }

    external fun nativeStart(data: ByteArray, assets: ByteArray, port: Int): Int
    external fun nativeStop(): Int
    external fun nativePort(): Int
    external fun nativeRunning(): Int
    external fun nativeVersion(): Int
    external fun nativeError(): ByteArray
    external fun nativeClose(): Int
}
```

The JNI export names depend on the package and class name. If they change, update the C++ symbols to match. Keep the JNI class from R8 renaming:

```proguard
-keep class com.example.edupixel.NativeBridge { *; }
```

### 7.6 EduPixelRuntime.kt

A process-wide single-thread executor owns all lifecycle calls. The Kotlin layer supplies the asset extraction and stable data path.

```kotlin
package com.example.edupixel

import android.content.Context
import android.content.res.AssetManager
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors

object EduPixelRuntime {
    private val worker = Executors.newSingleThreadExecutor()
    private var terminal = false  // accessed only by worker

    private fun copyTree(assets: AssetManager, from: String, to: File) {
        val children = assets.list(from).orEmpty()
        if (children.isNotEmpty()) {
            check(to.isDirectory || to.mkdirs())
            children.forEach { name ->
                copyTree(assets, "$from/$name", File(to, name))
            }
        } else {
            check(to.parentFile!!.isDirectory || to.parentFile!!.mkdirs())
            assets.open(from).use { input ->
                to.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun prepareAssets(context: Context): File {
        val version = File(context.filesDir, "edupixel-ui/build17")
        val target = File(version, "public")
        val marker = File(version, ".ready")
        if (marker.isFile && File(target, "index.html").isFile) return target

        // Only this version's disposable UI is removed; never user data.
        check(!version.exists() || version.deleteRecursively())
        copyTree(context.assets, "edupixel/public", target)
        check(File(target, "index.html").isFile)
        marker.writeText("build17")
        return target
    }

    private fun diagnostic(): String =
        NativeBridge.nativeError().toString(Charsets.UTF_8)
            .ifBlank { "EduPixel native operation failed" }

    fun start(context: Context, port: Int = 0): CompletableFuture<Int> {
        val app = context.applicationContext
        return CompletableFuture.supplyAsync({
            check(!terminal) { "Runtime was closed or failed teardown" }
            require(port in 0..65535)
            // Reuse the process-wide server on Activity recreation.
            if (NativeBridge.nativeRunning() == 1) {
                val current = NativeBridge.nativePort()
                check(port == 0 || current == port) {
                    "EduPixel is already running on port $current"
                }
                current
            } else {
                val data = File(app.filesDir, "edupixel-data")
                val assets = prepareAssets(app)
                val actual = NativeBridge.nativeStart(
                    data.absolutePath.toByteArray(Charsets.UTF_8),
                    assets.absolutePath.toByteArray(Charsets.UTF_8),
                    port
                )
                check(actual > 0) { diagnostic() }
                actual
            }
        }, worker)
    }

    fun stop(): CompletableFuture<Unit> =
        CompletableFuture.supplyAsync({
            check(!terminal)
            check(NativeBridge.nativeStop() == 0) { diagnostic() }
            Unit
        }, worker)

    // Final process-level shutdown: this object will not start again.
    fun close(): CompletableFuture<Unit> =
        CompletableFuture.supplyAsync({
            check(!terminal)
            terminal = true
            check(NativeBridge.nativeClose() == 0) { diagnostic() }
            Unit
        }, worker)
}
```

Use `stop()` when the server will be restarted later. Use `close()` for intentional final shutdown; when no further work is possible the host can additionally shut down its worker executor. Do not call close on ordinary Activity destruction or rotation; server lifetime is a process-level decision.

### 7.7 Manifest and local HTTP policy

Merge the following into the application's manifest. Internet permission is required for socket networking, including the in-process local HTTP server, and does not require a runtime permission prompt.

```xml
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.INTERNET" />
    <application
        android:networkSecurityConfig="@xml/network_security_config"
        android:allowBackup="false">
        <activity
            android:name=".MainActivity"
            android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
```

`res/xml/network_security_config.xml`:

```xml
<?xml version="1.0" encoding="utf-8"?>
<network-security-config>
    <base-config cleartextTrafficPermitted="false" />
    <domain-config cleartextTrafficPermitted="true">
        <domain>127.0.0.1</domain>
    </domain-config>
</network-security-config>
```

This configuration permits the loopback HTTP origin while leaving non-loopback cleartext destinations disabled. Use the same host string in every client URL; do not substitute `localhost` or `::1` without adjusting the policy and checking the listener. Check Android's backup and data-extraction configuration separately for your distribution.

### 7.8 MainActivity.kt — display the built-in interface

```kotlin
package com.example.edupixel

import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView

class MainActivity : Activity() {
    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Starting EduPixel…" })

        EduPixelRuntime.start(applicationContext).whenComplete { port, failure ->
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (failure != null) {
                    setContentView(TextView(this).apply {
                        text = "EduPixel startup failed.\n" +
                            (failure.cause?.message ?: failure.message.orEmpty())
                    })
                    return@runOnUiThread
                }

                val view = WebView(this)
                webView = view
                view.settings.javaScriptEnabled = true
                view.settings.domStorageEnabled = true
                view.settings.allowFileAccess = false
                view.settings.allowContentAccess = false
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)

                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest
                    ): Boolean {
                        val uri = request.url
                        return uri.scheme != "http" ||
                            uri.host != "127.0.0.1" || uri.port != port
                    }
                }
                setContentView(view)
                view.loadUrl("http://127.0.0.1:$port/")
            }
        }
    }

    override fun onDestroy() {
        webView?.destroy()
        webView = null
        super.onDestroy()
    }
}
```

The WebView must enable JavaScript because the supplied UI uses it. Avoid exposing JavaScript-to-native interfaces to web content. Use the same exact loopback origin and the returned port.

The sample covers embedded display and local authentication. Implement WebChromeClient features and Android-side document upload, printing, downloads, sharing or external links explicitly when your application needs them. Restrict navigation and subresource loading to the intended origins according to your application's security policy.

For a custom interface, omit the WebView and use an Android HTTP client with cookie persistence. Never perform HTTP calls on the UI thread. For a service expected to remain active when the app is backgrounded, implement an Android service consistent with background execution restrictions; process termination ends the embedded server.

## 8. HTTP service and authentication

### 8.1 Base URL and health

Use the actual returned port:

```text
http://127.0.0.1:<port>/
```

| Request | Purpose | Authentication |
|---|---|---|
| `GET /` | Application page; redirects unauthenticated clients to login | Session |
| `GET /login.html` | Login interface | None |
| `GET /api/health` | Service reachability | None |

Health response: HTTP 200, JSON equivalent to:

```json
{"status":"ok","db":"sqlite"}
```

JSON member order is not significant. The health endpoint is a lightweight service check; it does not execute a new database integrity check per request. Startup has already run database initialization.

### 8.2 First login and sessions

A newly initialized database creates the initial administrator account:

* Username: `admin`
* Initial password: `admin`

The account is flagged for mandatory password change. Choose a different password at least 12 characters long immediately. An existing database retains its account credentials; do not reset users or recreate the database to solve a login problem.

| HTTP method and route | JSON body | Response |
|---|---|---|
| `POST /api/auth/login` | `username`, `password` | Profile + session cookie |
| `GET /api/auth/session` | None | Current profile |
| `POST /api/auth/password` | `password`, `current_password` (current password not required for forced first change) | `{"ok":true}` and renewed session cookie |
| `POST /api/auth/logout` | None | `{"ok":true}` and session invalidation |

Profile fields: `username` (string), `is_admin` (boolean), `teacher_id` (ID or null), `must_change_password` (boolean).

The session uses an `edupixel_session` HTTP cookie with path `/`, HttpOnly, SameSite=Strict and an eight-hour maximum age. Preserve and resend the server's cookie rather than reading it through JavaScript or storing the administrator password. A successful password change revokes previous sessions and obtains a new one. Stop clears in-memory sessions; the client must authenticate again after restart. If the `EDUPIXEL_SECURE_COOKIE=true` environment option is enabled, plain local HTTP will not work with clients that enforce Secure cookies.

Example on a machine where the server is reachable at the sample port (e.g. an Android shell or an authorized adb forwarding session). The password is only the fresh-install default; do not log production credentials. Use a temporary cookie file for development:

```sh
BASE=http://127.0.0.1:8080
JAR=$(mktemp)
curl -fsS "$BASE/api/health"
curl -fsS -c "$JAR" -H 'Content-Type: application/json' \
  -d '{"username":"admin","password":"admin"}' \
  "$BASE/api/auth/login"
# Set a user-chosen password via the built-in login UI or the password endpoint.
curl -fsS -b "$JAR" "$BASE/api/auth/session"
rm -f "$JAR"
```

Replace the sample port with the actual local or forwarded port. A desktop's loopback is different from the device's loopback.

### 8.3 Application service routes

The following HTTP resource groups are registered in Build 17. Operations and authorization vary by resource; a group listing does not imply every HTTP verb is available.

| Base path | Purpose |
|---|---|
| `/api/technical-settings` | Administrator network settings; embedded mode remains loopback |
| `/api/school-settings` | School configuration |
| `/api/users` | User accounts |
| `/api/teachers` | Teacher records |
| `/api/subjects` | Subjects |
| `/api/academic-years` | Academic years |
| `/api/classes` | Classes |
| `/api/class-subjects` | Class-subject associations |
| `/api/students` | Students, including student photo routes |
| `/api/enrollments` | Enrollment and attendance |
| `/api/grades` | Grades |
| `/reports/` | Specific supplied report pages |
| `/transcript/` | Transcript interface |

The supplied web UI is the complete application client. This table is an overview of the HTTP service, not an OpenAPI specification or a guarantee of a stable versioned REST schema. For independent integrations implementing a replacement client, use the exported native lifecycle contract and obtain the endpoint-level schema for the specific release separately.

### 8.4 Common JSON operations for custom clients

For the ordinary collection resources (users, teachers, subjects, academic years, classes, class subjects, students, enrollments and grades), the common pattern is GET and POST on the collection, and GET, PUT/PATCH and DELETE on a numeric ID route. Permissions, record state and foreign-key relationships may prohibit an otherwise supported operation. Use UTF-8 JSON with `Content-Type: application/json` for JSON writes.

| Resource | Core create-request fields |
|---|---|
| Users | `username`, `password`; optional `is_active` |
| Teachers | `full_name`; optional `user_id` |
| Subjects | `name` |
| Academic years | `name`, `start_date`, `end_date` |
| Classes | `name`, `grade_level`, `section_group`, `academic_year_id`; optional homeroom teacher and instructional/deprivation day settings |
| Class subjects | `class_id`, `subject_id`; optional `teacher_id`, `sort_order` |
| Students | `first_name`, `father_name`, `asas_number`; optional demographic details and civil birth date |
| Enrollments | `student_id`, `class_id`; optional term status and attendance values |
| Grades | `enrollment_id`, `class_subject_id`, `term`, `score` |

Term values are `TERM_1` and `TERM_2`. Course and attendance constraints are enforced by the server. Do not calculate or overwrite finalized results by direct database modification.

For example, after authentication and any mandatory password change, an administrator can create a subject with:

```sh
curl -fsS -b "$JAR" -H 'Content-Type: application/json' \
  -d '{"name":"Mathematics"}' "$BASE/api/subjects"
```

This is a compact request-oriented overview rather than an exhaustive HTTP schema; use the bundled UI for specialized reporting, attendance, result finalization and photo workflows.

### 8.5 HTTP error handling

The HTTP layer uses conventional statuses, including 400 for invalid requests, 401 for unauthenticated requests, 403 for restricted actions (including a required password change), 404 for unavailable resources, 405 for unsupported methods, 429 for rate-limited login and 500 for server errors. Preserve the original HTTP status and any returned JSON diagnostic. Respect administrator and teacher authorization boundaries.

Cross-site and same-site-but-cross-origin browser write requests identified by `Sec-Fetch-Site` are rejected. Use the supplied same-origin UI or an authorized native HTTP client. Do not disable security checks or expose a proxy to untrusted network clients.

## 9. Data, security and upgrades

* Database filename: `school.db` under the passed data directory. SQLite foreign keys are enabled; connection busy timeout is 5000 ms; initialization uses WAL journaling.
* Student photos reside at `<data>/data/student-photos/<student-id>.jpg`. The photo-processing code accepts JPEG or PNG, limits decoded dimensions to 12 megapixels and scales the longest dimension to at most 1200 pixels. Build 17's image-runtime limitation is discussed below.
* The data directory includes personal school records. Protect it using the Android application sandbox and the device's security controls. Do not log credentials, session cookies or student data.
* Loopback binding prevents direct LAN listening but is **not** a substitute for authentication: software on the device may be able to connect to the loopback port. Use a strong administrator password and retain the server's session controls.
* Stop the server before offline backups, restore operations, or data-directory replacement. For an offline filesystem backup preserve the complete data directory, including any SQLite sidecar files if present; do not copy a live database file by itself. Use a consistent SQLite backup mechanism for live backups.
* Do not write to database tables directly from another component while the server is using them. Use the application API or controlled offline administration.
* The data directory survives ordinary app updates but can be removed when an app is uninstalled or its data is cleared. Arrange authorized, secure backups when school records must persist.
* On upgrade, preserve the data path. Stage each release's UI assets in a separate versioned directory and only start after a full asset copy. Validate backups and schema compatibility before migration. ABI version 1 alone does not guarantee database downgrade compatibility.
* Keep native library and native headers from the same release. An APK update should package matching versions of the binary and its web assets.

## 10. Troubleshooting and build-specific limitations

### 10.1 Build 17 binary findings

The release was successfully built and its archive checked against the SHA-256 manifest. ELF inspection confirms the AArch64 Android API-32 binary, the six EduPixel C exports, the GraalVM isolate functions, and the direct Android link dependencies listed earlier.

Two additional runtime dependency findings are relevant to integrators:

1. **SQLite JDBC:** The primary binary contains SQLite JDBC loader code and a resource-path string `org/sqlite/native/Linux/x86_64/libsqlitejdbc.so`. The delivered archive does not contain a standalone ARM64/Bionic `libsqlitejdbc.so`. Because the database is initialized during start, a SQLite native loading failure can prevent startup. The presence of the resource path is static evidence, not a complete runtime execution trace. If the device reports an incompatible architecture, missing SQLite native library, or native JDBC loading error, the producer must supply a compatible SQLite native configuration or rebuild the native image with the appropriate Android implementation. Android's built-in SQLite Java API does not automatically satisfy SQLite JDBC native calls.
2. **AWT and image processing:** All six auxiliary desktop JDK libraries listed in section 2 are x86-64 ELF objects with GNU/Linux dependencies, including libraries such as `libc.so.6` and `libjava.so`. They cannot be loaded in an ARM64 Android process. Do not place them in the APK's ARM64 native library directory. Student photo normalization uses Java AWT/ImageIO; those operations require a working Android-compatible image runtime. A compatible implementation or revised producer build is required if it attempts to use these desktop libraries.

These are release-specific packaging/runtime findings, not changes to the public ABI. No Android device execution results accompany this binary inspection. Complete the on-device acceptance sequence below before deployment with real records. In particular, a successful link or isolate creation alone does not establish that SQLite and photo processing are operational.

### 10.2 Common integration errors

| Symptom | Likely cause / action |
|---|---|
| `INSTALL_FAILED_NO_MATCHING_ABIS` | APK lacks a device-compatible ABI; use ARM64 Android and verify package contents |
| `UnsatisfiedLinkError: library ... not found` | APK missing a native dependency; inspect APK and linker logs |
| `dlopen failed: ... wrong ELF class / unexpected e_machine` | An incompatible binary was packaged; do not package desktop x86-64 libraries |
| `dlopen failed` with undefined symbol | API mismatch or unresolved runtime dependency; inspect exact symbol and target API |
| JNI method not found | Package/class names mismatch the C++ JNI functions or R8 renamed the class |
| Loader searches an absolute local build path | Check adapter DT_NEEDED; use `IMPORTED_NO_SONAME TRUE` and correct CMake packaging |
| Nonzero `graal_create_isolate` | Report GraalVM status and logcat; verify device architecture and runtime compatibility |
| `edupixel_start` returns -1 | Read `edupixel_get_last_error` before another lifecycle operation |
| `Missing public/index.html` | Wrong or incomplete extracted assets directory |
| Permission denied / cannot create file | Use a writable private storage directory; verify free space |
| SQLite native-load error / `No native library found` | Review Build 17's SQLite dependency finding above |
| Address already in use | Select port 0, or choose a different free fixed port |
| Start returns -1 with already running | Do not duplicate server instances; query current port or stop first |
| WebView shows cleartext denied | Check manifest and local network security configuration |
| `ERR_CONNECTION_REFUSED` | Server is stopped, start failed, wrong port, or wrong device/origin |
| Login loops | Ensure cookies are enabled and the same host and port are used; handle initial password change |
| Empty or broken reports | Check matching complete `public/` asset tree; inspect WebView console |
| Photo uploads fail with AWT / ImageIO native errors | Build-specific auxiliary library incompatibility; use a producer build with supported photo processing |
| UI freezes on start/stop | Move native lifecycle calls and storage extraction to a dedicated worker |
| Native crash during status or teardown | Check isolate/thread ownership; do not use detached or destroyed thread handles |

Useful device-side diagnostics:

```sh
adb shell getprop ro.build.version.sdk
adb shell getprop ro.product.cpu.abilist
adb logcat
```

On the development machine:

```sh
file arm64-v8a/libedupixel.so
readelf -h arm64-v8a/libedupixel.so
readelf -n arm64-v8a/libedupixel.so
readelf -d arm64-v8a/libedupixel.so
nm -D --defined-only arm64-v8a/libedupixel.so | grep -E 'edupixel_|graal_'
```

The Android NDK's LLVM equivalents can be used where GNU binutils are not installed.

## 11. Integration acceptance checklist

Use a disposable test database on an ARM64 Android device at API 32 or later. Record the device, API level, APK version, build identity and first native error when reporting issues.

- [ ] Archive checksums pass; only Android-compatible libraries are packaged.
- [ ] APK installs and native library loads in the application process.
- [ ] GraalVM isolate creation returns 0; ABI reports 1.
- [ ] Startup with missing assets returns -1 and diagnostic text is retrievable without truncation.
- [ ] Valid startup returns a positive port and initializes `school.db`.
- [ ] `edupixel_is_running` returns 1; `edupixel_get_port` matches start result.
- [ ] Duplicate raw start fails; stop remains possible.
- [ ] HTTP health returns 200 and the expected JSON.
- [ ] UI loads all assets; fresh admin login requires password change.
- [ ] Login with updated credentials, ordinary records and permission restrictions operate correctly.
- [ ] Test representative school workflows and reports; test JPEG and PNG photo handling independently.
- [ ] Stop returns 0; port becomes 0 and running becomes 0.
- [ ] Repeated stop returns 0; server restart works with the same data directory and records persist.
- [ ] Sessions are invalidated on restart; application rotation does not create another isolate.
- [ ] Final teardown returns 0; no host calls use destroyed thread handles.
- [ ] Test app process restart, backup/restore, large records and supported device/API variants before distribution.

## 12. Release identity and references

Release: https://github.com/KudoPixel/edupixel-test/releases/tag/android-46141074398-1

Workflow: https://github.com/KudoPixel/edupixel-test/actions/runs/46141074398

Main native library SHA-256:

```text
ef6b7273b3eace02643e4258f6c6706d6d6221f45c610722904ee0616577c350
```

Build provenance from the distributed source-versions.txt:

```text
LabsJDK=jvmci-25.6-b29
Mobile=e680e51b4cd166a9da1cb325758482f0f9485978
MobileFix=a4899b4917c8bc6a9726d38a35ae79ee0f4364aa
Graal=db58d6521e3030e12eb3a26bfb1a92f0123c6de9
AndroidAPI=32
```

The binary headers, ELF metadata, release archive and implementation at the pinned revision are the basis for this reference. Platform integration references:

* [GraalVM Native Image C API](https://www.graalvm.org/dev/reference-manual/native-image/native-code-interoperability/C-API/)
* [Android Developers — Configure CMake](https://developer.android.com/studio/projects/configure-cmake)
* [Android Developers — Link Gradle to a native library](https://developer.android.com/studio/projects/gradle-external-native-builds)
* [Android Developers — Network security configuration](https://developer.android.com/privacy-and-security/security-config)

**End of reference — EduPixel Native Android SDK, ABI 1 / Build 17.**
