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
    inline constexpr uintptr_t GEngine      = 0xFC70A70;
    inline constexpr uintptr_t GObjects     = 0xF9AE670;
    inline constexpr uintptr_t GNames       = 0xF6CA2D0;

    // GEngine -> GameViewport -> World
    inline constexpr uintptr_t GameViewport = 0x0810; // UEngine::GameViewport
    inline constexpr uintptr_t ViewportWorld = 0x0078; // UGameViewportClient::World

    // UWorld -> ULevel -> TArray<AActor*>
    inline constexpr uintptr_t PersistentLevel    = 0x0030; // UWorld::PersistentLevel
    inline constexpr uintptr_t Levels             = 0x0440; // UWorld::Levels (Data ptr)
    inline constexpr uintptr_t LevelsCount        = 0x0448; // UWorld::Levels (Count int32)
    inline constexpr uintptr_t OwningGameInstance = 0x0470; // UWorld::OwningGameInstance
    inline constexpr uintptr_t ActorArray         = 0x00A0; // ULevel::Actors (Data ptr)
    inline constexpr uintptr_t ActorCount         = 0x00A8; // ULevel::Actors (Count int32)

    // Camera chain (non-encrypted): UWorld -> NetDriver -> ServerConnection -> PlayerController -> PlayerCameraManager -> CameraCache.POV
    inline constexpr uintptr_t NetDriver           = 0x0038; // UWorld::NetDriver
    inline constexpr uintptr_t ServerConnection    = 0x0078; // UNetDriver::ServerConnection
    inline constexpr uintptr_t PlayerController    = 0x0030; // UPlayer::PlayerController
    inline constexpr uintptr_t PlayerCameraManager = 0x0548; // APlayerController::PlayerCameraManager
    inline constexpr uintptr_t CameraCachePOV      = 0x0530; // CameraCache (0x0520) + POV (0x10)

    // AActor / ASTExtraCharacter
    inline constexpr uintptr_t RootComponent    = 0x0208; // AActor::RootComponent
    inline constexpr uintptr_t RelativeLocation = 0x01E4; // USceneComponent::RelativeLocation (FVector)
    inline constexpr uintptr_t Health           = 0x0E70; // ASTExtraCharacter::Health (float)
    inline constexpr uintptr_t HealthMax        = 0x0E74; // ASTExtraCharacter::HealthMax (float)
    inline constexpr uintptr_t TeamID           = 0x0604; // ASTExtraBaseCharacter::TeamID (int32)
}
