// Bcore/src/main/cpp/Hook/PacketShieldHook.h
#ifndef CRYONEX_PACKET_SHIELD_HOOK_H
#define CRYONEX_PACKET_SHIELD_HOOK_H

#include <string>

class PacketShieldHook {
public:
    // Called from JNI before enableIO() to pass shared config & stats file paths.
    static void configure(bool enabled, const char *configPath, const char *statsPath);

    // Starts the in-process Lua VM watcher if enabled and running inside a supported game guest.
    static void init();
};

#endif // CRYONEX_PACKET_SHIELD_HOOK_H
