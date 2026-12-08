// CryonexApp/Bcore/src/main/cpp/Hook/FileSystemHook.cpp
// context: C++ / FileSystemHook / Android Bionic ARM64 / com.cryonex.app:p0 libc isolation
#include "FileSystemHook.h"
#include "../Log.h"

void FileSystemHook::init() {
    static bool sInitialized = false;
    if (sInitialized) return;
    sInitialized = true;

    // Zero-patch mode: leave libc.so .text intact (inline DobbyHook on bionic
    // open*/access/stat*/readlink*/opendir triggers -fstack-protector, RefBase
    // corruption, and libanogs rt_sigaction SIGBUS detection in UE4/Tersafe).
    // Path isolation stays active via Java UnixFileSystemHook and IOCore rules.
    ALOGD("FileSystemHook: zero-patch mode active (libc.so .text untouched; Java UnixFileSystemHook/IOCore active)");
}
