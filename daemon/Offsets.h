#pragma once
#include <cstdint>

/**
 * Cryonex PUBG Mobile Global (com.tencent.ig, 64-bit arm64-v8a) Offsets
 *
 * IMPORTANT:
 * - All values default to 0 (UNSET). Never use guessed offsets.
 * - After dumping libUE4.so on your target PUBG Mobile build, fill in the
 *   verified RVAs (from libUE4.so base) and struct member offsets below,
 *   update TARGET_GAME_VERSION, and push to GitHub to rebuild Cryonex.apk.
 */
namespace Offsets {
    inline constexpr const char* TARGET_PACKAGE      = "com.tencent.ig";
    inline constexpr const char* TARGET_GAME_VERSION = "UNSET";

    // Global RVAs (relative to libUE4.so base address)
    inline constexpr uintptr_t GWorld       = 0x0; // UNSET: UWorld* global pointer RVA
    inline constexpr uintptr_t GNames       = 0x0; // UNSET: FNamePool / GNames RVA
    inline constexpr uintptr_t ViewMatrix   = 0x0; // UNSET: ViewMatrix / VMatrix pointer RVA

    // UWorld -> ULevel -> TArray<AActor*>
    inline constexpr uintptr_t PersistentLevel = 0x0; // UNSET: UWorld::PersistentLevel
    inline constexpr uintptr_t ActorArray      = 0x0; // UNSET: ULevel::Actors (Data ptr)
    inline constexpr uintptr_t ActorCount      = 0x0; // UNSET: ULevel::Actors (Count int32)

    // AActor / ASTExtraPlayerCharacter
    inline constexpr uintptr_t RootComponent    = 0x0; // UNSET: AActor::RootComponent
    inline constexpr uintptr_t RelativeLocation = 0x0; // UNSET: USceneComponent::RelativeLocation (Vec3)
    inline constexpr uintptr_t Health           = 0x0; // UNSET: float Health
    inline constexpr uintptr_t HealthMax        = 0x0; // UNSET: float HealthMax
    inline constexpr uintptr_t TeamID           = 0x0; // UNSET: int32 TeamID
    inline constexpr uintptr_t bIsAI            = 0x0; // UNSET: bool bIsAI (bot flag)

    inline constexpr bool AreCoreOffsetsConfigured() {
        return GWorld != 0x0 && ViewMatrix != 0x0 &&
               PersistentLevel != 0x0 && ActorArray != 0x0 &&
               RootComponent != 0x0 && RelativeLocation != 0x0;
    }
}
