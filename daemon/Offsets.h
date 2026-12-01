#pragma once
#include <cstdint>

/**
 * Cryonex PUBG Mobile Global (com.tencent.ig, 64-bit arm64-v8a) Offsets
 * Source: Live MobileDumper-7 v2.2.0 dump on com.tencent.ig v4.7.0 (UE 4.18.1)
 */
namespace Offsets {
    inline constexpr const char* TARGET_PACKAGE      = "com.tencent.ig";
    inline constexpr const char* TARGET_GAME_VERSION = "4.7.0";

    // Global RVAs (relative to libUE4.so base address)
    inline constexpr uintptr_t GEngine      = 0x0FC70A70;
    inline constexpr uintptr_t GObjects     = 0x0F9AE670; // TUObjectArray (Objects @ +0x10, NumElements @ +0x1C, Stride 0x18)
    inline constexpr uintptr_t GNames       = 0x0F6CA2D0; // Manager -> +0x110 (272) -> *GNamesPtr -> Chunks[idx/0x4000][idx%0x4000] + 0x0C

    // UObject
    inline constexpr uintptr_t UObjectClass = 0x0010;
    inline constexpr uintptr_t UObjectName  = 0x0018;
    inline constexpr uintptr_t UObjectOuter = 0x0020;

    // GEngine -> GameViewport -> World -> PersistentLevel
    inline constexpr uintptr_t GameViewport    = 0x0810;
    inline constexpr uintptr_t ViewportWorld   = 0x0078;
    inline constexpr uintptr_t PersistentLevel = 0x0030;

    // APlayerCameraManager
    inline constexpr uintptr_t CameraCacheTimeStamp = 0x0520; // FCameraCacheEntry::TimeStamp (float)
    inline constexpr uintptr_t CameraCachePOV       = 0x0530; // FCameraCacheEntry::POV (FMinimalViewInfo)

    // AActor / USceneComponent / ACharacter
    inline constexpr uintptr_t RootComponent     = 0x0208; // AActor::RootComponent
    inline constexpr uintptr_t RelativeLocation  = 0x01E4; // USceneComponent::RelativeLocation (FVector)
    inline constexpr uintptr_t CapsuleComponent  = 0x0520; // ACharacter::CapsuleComponent
    inline constexpr uintptr_t CapsuleHalfHeight = 0x09F8; // UCapsuleComponent::CapsuleHalfHeight (float)

    // AUAECharacter / ASTExtraCharacter (verified from Gameplay_classes.hpp & ShadowTrackerExtra_classes.hpp)
    inline constexpr uintptr_t PlayerName = 0x0960; // AUAECharacter::PlayerName (FString: TArray<wchar_t>)
    inline constexpr uintptr_t TeamID     = 0x09A8; // AUAECharacter::TeamID (int32)
    inline constexpr uintptr_t bIsAI     = 0x0A50; // AUAECharacter::bIsAI (bool)
    inline constexpr uintptr_t bEnsure   = 0x0A69; // AUAECharacter::bEnsure (bool)
    inline constexpr uintptr_t Health    = 0x0E70; // ASTExtraCharacter::Health (float)
    inline constexpr uintptr_t HealthMax = 0x0E74; // ASTExtraCharacter::HealthMax (float)
    inline constexpr uintptr_t bDead     = 0x0E8C; // ASTExtraCharacter::bDead (bit 0)

    // Skeleton / Mesh (com.tencent.ig v4.7.0 dump)
    inline constexpr uintptr_t Mesh                    = 0x0510; // ACharacter::Mesh (USkeletalMeshComponent*)
    inline constexpr uintptr_t ComponentToWorld        = 0x0000; // UNKNOWN: verify USceneComponent::ComponentToWorld in libUE4.so
    inline constexpr uintptr_t BoneArray               = 0x0000; // UNKNOWN: verify USkinnedMeshComponent::CachedBoneSpaceTransforms in libUE4.so

    // Held Weapon (com.tencent.ig v4.7.0 dump)
    inline constexpr uintptr_t WeaponManagerComponent  = 0x2768; // ASTExtraBaseCharacter::WeaponManagerComponent
    inline constexpr uintptr_t CurrentWeaponReplicated = 0x05E8; // UWeaponManagerComponent::CurrentWeaponReplicated
    inline constexpr uintptr_t CurrentWeaponSimulate   = 0x05F8; // UWeaponManagerComponent::CurrentWeaponSimulate
}
