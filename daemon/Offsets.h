// CryonexApp/daemon/Offsets.h — PUBG Mobile Global (com.tencent.ig) & Flash (com.tencent.igfit) v4.7.0 (UE 4.18.1, arm64-v8a)
#pragma once
#include <cstdint>

/**
 * Cryonex V1.6.1 Multi-Client Offsets (64-bit arm64-v8a, UE 4.18.1)
 * Verified live via MobileDumper-7 v2.2.0 + memory verification:
 *   - Global (com.tencent.ig   v4.7.0): GEngine=0x0FC70A70, GObjects=0x0F9AE670, GNames=0x0F6CA2D0
 *   - FLASH  (com.tencent.igfit v4.7.0): GEngine=0x0FC4CB80, GObjects=0x0F98A670, GNames=0x0F6A62D0
 *   - Class/property layouts & ULevel::GetActorsArray decryptors (Enc_1..Enc_4) verified 100% identical on v4.7.0.
 */
namespace Offsets {
    inline constexpr int GAME_GLOBAL = 0;
    inline constexpr int GAME_FLASH  = 1;
    inline constexpr int GAME_KR     = 2;
    inline constexpr int GAME_BGMI   = 3;
    inline constexpr int GAME_VN     = 4;
    inline constexpr int GAME_TW     = 5;
    inline constexpr int GAME_COUNT  = 6;

    struct GameProfile {
        int id;
        const char* name;
        const char* packageName;
        uintptr_t gEngine;
        uintptr_t gObjects;
        uintptr_t gNames;
        bool supported;
    };

    inline constexpr GameProfile PROFILES[GAME_COUNT] = {
        { GAME_GLOBAL, "Global", "com.tencent.ig",      0x0FC70A70, 0x0F9AE670, 0x0F6CA2D0, true  },
        { GAME_FLASH,  "FLASH",  "com.tencent.igfit",   0x0FC4CB80, 0x0F98A670, 0x0F6A62D0, true  },
        { GAME_KR,     "KR",     "com.pubg.krmobile",   0x0,        0x0,        0x0,        false },
        { GAME_BGMI,   "BGMI",   "com.pubg.imobile",    0x0,        0x0,        0x0,        false },
        { GAME_VN,     "VN",     "com.vng.pubgmobile",  0x0,        0x0,        0x0,        false },
        { GAME_TW,     "TW",     "com.rekoo.pubgm",     0x0,        0x0,        0x0,        false },
    };

    inline constexpr const char* TARGET_PACKAGE      = "com.tencent.ig";
    inline constexpr const char* TARGET_GAME_VERSION = "4.7.0";

    // Default Global RVAs (relative to libUE4.so base address)
    inline constexpr uintptr_t GEngine      = 0x0FC70A70;
    inline constexpr uintptr_t GObjects     = 0x0F9AE670; // TUObjectArray (Objects @ +0x10, NumElements @ +0x1C, Stride 0x18)
    inline constexpr uintptr_t GNames       = 0x0F6CA2D0; // Manager -> +0x110 (272) -> *GNamesPtr -> Chunks[idx/0x4000][idx%0x4000] + 0x0C

    // UObject / UStruct (UE 4.18.1, verified from GObjects-Dump-WithProperties.txt)
    inline constexpr uintptr_t UObjectClass       = 0x0010;
    inline constexpr uintptr_t UObjectName        = 0x0018;
    inline constexpr uintptr_t UObjectOuter       = 0x0020;
    inline constexpr uintptr_t UStructSuperStruct = 0x0030; // UStruct::SuperStruct (UField size 0x30)

    // GEngine -> GameViewport -> World -> PersistentLevel / LocalPlayer
    inline constexpr uintptr_t GameViewport        = 0x0810; // UEngine::GameViewport
    inline constexpr uintptr_t ViewportWorld       = 0x0078; // UGameViewportClient::World
    inline constexpr uintptr_t ViewportGameInst    = 0x0080; // UGameViewportClient::GameInstance
    inline constexpr uintptr_t PersistentLevel     = 0x0030; // UWorld::PersistentLevel
    inline constexpr uintptr_t UWorldLevels        = 0x0440; // UWorld::Levels (TArray<ULevel*>)
    inline constexpr uintptr_t UWorldCurrentLevel  = 0x0468; // UWorld::CurrentLevel
    inline constexpr uintptr_t ULevelActors        = 0x00A0; // ULevel::Actors (TArray<AActor*>, unencrypted)
    inline constexpr uintptr_t ULevelActorsForGC   = 0x00B0; // ULevel::ActorsForGC (TArray<AActor*>)

    // ULevel::GetActorsArray encryption (verified from libUE4_dumped.so @ 0x0ADE5AB8..0x085CCE10)
    inline constexpr uintptr_t ULevelActorsEncFlag = 0x0440; // int32_t (!= 0 when ULevel::Actors is encrypted)
    inline constexpr uintptr_t ULevelActorsReloc   = 0x0448; // Case 0: inline relocated TArray<AActor*>
    inline constexpr uintptr_t ULevelEnc_1         = 0x0458; // Case 1: 0xA0-byte scatter table (tbl[0x80] + idx[8] @ +0x80)
    inline constexpr uintptr_t ULevelEnc_2         = 0x0460; // Case 2: boxed uint64_t, per-byte +0xFC mod 256
    inline constexpr uintptr_t ULevelEnc_3         = 0x0468; // Case 3: boxed uint64_t, 64-bit ROR 56 ((v >> 56) | (v << 8))
    inline constexpr uintptr_t ULevelEnc_4         = 0x0470; // Case 4: boxed uint64_t, XOR 0x00CDCD00ULL

    inline constexpr uintptr_t LocalPlayers            = 0x0048; // UGameInstance::LocalPlayers
    inline constexpr uintptr_t PlayerController        = 0x0030; // UPlayer::PlayerController
    inline constexpr uintptr_t ControllerPawn          = 0x04B8; // AController::Pawn
    inline constexpr uintptr_t ControllerCharacter     = 0x04C8; // AController::Character
    inline constexpr uintptr_t AcknowledgedPawn        = 0x0528; // APlayerController::AcknowledgedPawn
    inline constexpr uintptr_t PlayerCameraManager     = 0x0548; // APlayerController::PlayerCameraManager
    inline constexpr uintptr_t PC_STExtraBaseCharacter = 0x29F8; // ASTExtraPlayerController::STExtraBaseCharacter

    // APlayerCameraManager (verified from GObjects-Dump-WithProperties.txt)
    inline constexpr uintptr_t CameraPCOwner            = 0x04B0; // APlayerCameraManager::PCOwner
    inline constexpr uintptr_t CameraCacheTimeStamp     = 0x0520; // FCameraCacheEntry::TimeStamp (float)
    inline constexpr uintptr_t CameraCachePOV           = 0x0530; // FCameraCacheEntry::POV (FMinimalViewInfo)
    inline constexpr uintptr_t LastFrameCameraCacheTS   = 0x0AE0; // APlayerCameraManager::LastFrameCameraCache.TimeStamp
    inline constexpr uintptr_t LastFrameCameraCachePOV  = 0x0AF0; // APlayerCameraManager::LastFrameCameraCache.POV

    // AActor / USceneComponent / UPrimitiveComponent / ACharacter (verified from dump)
    inline constexpr uintptr_t ActorHidden             = 0x00E8; // AActor::bHidden (bit 0)
    inline constexpr uintptr_t ActorCollisionByte      = 0x00EC; // bit 1 (0x02): bActorEnableCollision
    inline constexpr uintptr_t ReplicatedMovement      = 0x0110; // AActor::ReplicatedMovement (FRepMovement: Vel +0x00, Loc +0x18)
    inline constexpr uintptr_t ActorDestroyedByte      = 0x01DC; // bit 3 (0x08): bActorIsBeingDestroyed
    inline constexpr uintptr_t RootComponent           = 0x0208; // AActor::RootComponent
    inline constexpr uintptr_t AttachParent            = 0x0188; // USceneComponent::AttachParent
    inline constexpr uintptr_t MovementVelocity        = 0x018C; // UMovementComponent::Velocity (FVector, cm/s)
    inline constexpr uintptr_t RelativeLocation        = 0x01E4; // USceneComponent::RelativeLocation (FVector)
    inline constexpr uintptr_t RelativeRotation        = 0x01F0; // USceneComponent::RelativeRotation (FRotator)
    inline constexpr uintptr_t ComponentVelocity       = 0x02C0; // USceneComponent::ComponentVelocity (FVector, cm/s)
    inline constexpr uintptr_t CompToWorldUpdated      = 0x02CC; // USceneComponent::bComponentToWorldUpdated (bit 0)
    inline constexpr uintptr_t SceneCompVisByte        = 0x02DC; // USceneComponent: bit 0 bVisible, bit 1 bHiddenInGame
    inline constexpr uintptr_t PrimLastSubmitTime      = 0x0484; // UPrimitiveComponent::LastSubmitTime (float)
    inline constexpr uintptr_t PrimLastRenderOnScreen  = 0x048C; // UPrimitiveComponent::LastRenderTimeOnScreen (float)
    inline constexpr uintptr_t MeshRecentlyRendered    = 0x13A0; // UPrimitiveComponent::bRecentlyRendered (uint8)
    inline constexpr uintptr_t CharacterMovement       = 0x0518; // ACharacter::CharacterMovement
    inline constexpr uintptr_t MovementMode            = 0x022C; // UCharacterMovementComponent::MovementMode (0=None,1=Walk,2=NavWalk,3=Fall,4=Swim,5=Fly)
    inline constexpr uintptr_t CurrentFloor            = 0x03A8; // UCharacterMovementComponent::CurrentFloor (FFindFloorResult: +0x00 flags, +0x04 FloorDist)
    inline constexpr uintptr_t CapsuleComponent        = 0x0520; // ACharacter::CapsuleComponent
    inline constexpr uintptr_t ReplicatedMovementMode  = 0x0590; // ACharacter::ReplicatedMovementMode (uint8)
    inline constexpr uintptr_t CapsuleHalfHeight       = 0x09F8; // UCapsuleComponent::CapsuleHalfHeight (float)

    // AUAECharacter / ASTExtraCharacter / ASTExtraBaseCharacter (verified from dump)
    inline constexpr uintptr_t PawnPlayerState   = 0x04D0; // APawn::PlayerState (APlayerState*)
    inline constexpr uintptr_t RemoteViewPitch   = 0x04D8; // APawn::RemoteViewPitch (uint8, compressed 0..255 -> 0..360 deg)
    inline constexpr uintptr_t PlayerName        = 0x0960; // AUAECharacter::PlayerName (FString: TArray<wchar_t>)
    inline constexpr uintptr_t CharPlayerUID     = 0x0998; // AUAECharacter::PlayerUID (FString)
    inline constexpr uintptr_t TeamID            = 0x09A8; // AUAECharacter::TeamID (int32)
    inline constexpr uintptr_t bIsAI             = 0x0A50; // AUAECharacter::bIsAI (bool)
    inline constexpr uintptr_t bIsMLAI           = 0x0A51; // AUAECharacter::bIsMLAI (Super / ML Bot)
    inline constexpr uintptr_t bIsAIWithPet      = 0x0A52; // AUAECharacter::bIsAIWithPet (AI Bot with Pet)
    inline constexpr uintptr_t bEnsure           = 0x0A69; // AUAECharacter::bEnsure (spawn/ensure flag — NOT exclusive to bots in v4.7.0)
    inline constexpr uintptr_t bMEnsure          = 0x0A6A;
    inline constexpr uintptr_t bRepEnsure        = 0x0A6B;
    inline constexpr uintptr_t bRepMEnsure       = 0x0A6C;
    inline constexpr uintptr_t Health            = 0x0E70; // ASTExtraCharacter::Health (float)
    inline constexpr uintptr_t HealthMax         = 0x0E74; // ASTExtraCharacter::HealthMax (float)
    inline constexpr uintptr_t bDead             = 0x0E8C; // ASTExtraCharacter::bDead (bool)
    inline constexpr uintptr_t CurrentVehicle    = 0x0EC0; // ASTExtraCharacter::CurrentVehicle (ASTExtraVehicleBase*)
    inline constexpr uintptr_t bIsGunADS         = 0x114C; // ASTExtraCharacter::bIsGunADS (bool)
    inline constexpr uintptr_t bIsWeaponFiring   = 0x18B0; // ASTExtraBaseCharacter::bIsWeaponFiring (bool)
    inline constexpr uintptr_t PoseState         = 0x18C0; // ASTExtraBaseCharacter::PoseState (uint8)
    inline constexpr uintptr_t bAIDropToGround   = 0x1DC0; // ASTExtraBaseCharacter::bAIDropToGround (bool: AI sky-spawn drop phase)
    inline constexpr uintptr_t STExtraPlayerState = 0x2558; // ASTExtraBaseCharacter::STExtraPlayerState (ASTExtraPlayerState*)
    inline constexpr uintptr_t bIsInObjectPool   = 0x3B0C; // ASTExtraBaseCharacter::bIsInObjectPool (bool: pooled inactive pawn)
    inline constexpr uintptr_t CharacterHide     = 0x3B30; // ASTExtraBaseCharacter::CharacterHide (+0 bHideIngame, +1 bStopTick, +2 bCloseCollision)

    // APlayerState / AUAEPlayerState (verified from GObjects-Dump-WithProperties.txt)
    inline constexpr uintptr_t PS_bIsABot        = 0x04DC; // APlayerState::bIsABot (bit 2 = 0x04)
    inline constexpr uintptr_t PS_PlayerUID      = 0x0668; // AUAEPlayerState::PlayerUID (FString)
    inline constexpr uintptr_t PS_MLAIStringUID  = 0x0678; // AUAEPlayerState::MLAIStringUID (FString, non-empty on ML-AI bots)
    inline constexpr uintptr_t PS_UID            = 0x06C8; // AUAEPlayerState::UID (uint64)
    inline constexpr uintptr_t PS_MLAIDisplayUID = 0x06D0; // AUAEPlayerState::MLAIDisplayUID (uint64, non-zero on ML-AI bots)
    inline constexpr uintptr_t PS_OpenID         = 0x06D8; // AUAEPlayerState::OpenID (FString)

    // Skeleton / Mesh (com.tencent.ig v4.7.0 dump + live scan)
    inline constexpr uintptr_t Mesh             = 0x0510; // ACharacter::Mesh (USkeletalMeshComponent*)
    inline constexpr uintptr_t ComponentToWorld = 0x0210; // USceneComponent::ComponentToWorld (FTransform)
    inline constexpr uintptr_t BoneArray        = 0x0A30; // USkinnedMeshComponent::CachedBoneSpaceTransforms (TArray<FTransform>)

    // Held Weapon, Clip Ammo, Ballistic Velocity & Recoil (verified from GObjects-Dump-WithProperties.txt v4.7.0)
    inline constexpr uintptr_t WeaponManagerComponent    = 0x2768; // ASTExtraBaseCharacter::WeaponManagerComponent
    inline constexpr uintptr_t CurrentWeaponReplicated   = 0x05E8; // UWeaponManagerComponent::CurrentWeaponReplicated
    inline constexpr uintptr_t CurrentWeaponSimulate     = 0x05F8; // UWeaponManagerComponent::CurrentWeaponSimulate
    inline constexpr uintptr_t CurBulletInClip           = 0x1038; // ASTExtraShootWeapon::CurBulletInClip.CurBulletNumInClip (int32)
    inline constexpr uintptr_t CurMaxBulletInClip        = 0x1050; // ASTExtraShootWeapon::CurMaxBulletNumInOneClip (int32)
    inline constexpr uintptr_t WeaponShootMode           = 0x1131; // ASTExtraShootWeapon::ShootMode (uint8)
    inline constexpr uintptr_t ShootWeaponEntityComp     = 0x13B8; // ASTExtraShootWeapon::ShootWeaponEntityComp (UShootWeaponEntity*)
    inline constexpr uintptr_t BulletFireSpeed           = 0x0570; // UShootWeaponEntity::BulletFireSpeed (float, cm/s)
    inline constexpr uintptr_t ShootInterval             = 0x05B0; // UShootWeaponEntity::ShootInterval (float, sec)
    inline constexpr uintptr_t VerticalRecoilMin         = 0x0BA8; // UShootWeaponEntity::RecoilInfo (0x0B90) + VerticalRecoilMin (0x18)
    inline constexpr uintptr_t VerticalRecoilMax         = 0x0BAC; // UShootWeaponEntity::RecoilInfo (0x0B90) + VerticalRecoilMax (0x1C)
    inline constexpr uintptr_t RecoilModifierStand       = 0x0BEC; // UShootWeaponEntity::RecoilInfo (0x0B90) + RecoilModifierStand (0x5C)
    inline constexpr uintptr_t RecoilModifierCrouch      = 0x0BF0; // UShootWeaponEntity::RecoilInfo (0x0B90) + RecoilModifierCrouch (0x60)
    inline constexpr uintptr_t RecoilModifierProne       = 0x0BF4; // UShootWeaponEntity::RecoilInfo (0x0B90) + RecoilModifierProne (0x64)
    inline constexpr uintptr_t AccessoriesVRecoilFactor  = 0x0BF8; // UShootWeaponEntity::AccessoriesVRecoilFactor (float)
    inline constexpr uintptr_t ScopeFov                  = 0x1DAC; // ASTExtraBaseCharacter::ScopeFov (float)

    // Vehicle Health / Fuel / Seats / Movement & DeathBox / PickUpWrapper (verified from dump)
    inline constexpr uintptr_t VehicleMesh             = 0x0BE8; // ASTExtraVehicleBase::Mesh
    inline constexpr uintptr_t VehicleSeats            = 0x0BF0; // ASTExtraVehicleBase::VehicleSeats
    inline constexpr uintptr_t SeatList                = 0x0268; // UVehicleSeatComponent::Seats
    inline constexpr uintptr_t SeatOccupiers           = 0x0288; // UVehicleSeatComponent::SeatOccupiers
    inline constexpr uintptr_t VehicleCommon           = 0x0C08; // ASTExtraVehicleBase::VehicleCommon
    inline constexpr uintptr_t FloatingVehicleMovement = 0x1D50; // ASTExtraFloatingVehicle::FloatingVehicleMovement
    inline constexpr uintptr_t VehicleMovement         = 0x1E50; // ASTExtraWheeledVehicle::VehicleMovement (UWheeledVehicleMovementComponent*)
    inline constexpr uintptr_t VehicleHPMax     = 0x0350; // UVehicleCommonComponent::HPMax
    inline constexpr uintptr_t VehicleHP        = 0x0354; // UVehicleCommonComponent::HP
    inline constexpr uintptr_t VehicleFuelMax   = 0x0438; // UVehicleCommonComponent::FuelMax
    inline constexpr uintptr_t VehicleFuel      = 0x043C; // UVehicleCommonComponent::Fuel
    inline constexpr uintptr_t PickUpDataList   = 0x0968; // APickUpListWrapperActor::PickUpDataList
    inline constexpr uintptr_t PickUpDefineID   = 0x05F8; // APickUpWrapperActor::DefineID (+0x04 TypeSpecificID)
    inline constexpr uintptr_t PickUpCount      = 0x0610; // APickUpWrapperActor::Count
    inline constexpr uintptr_t bCanBePickUp     = 0x0614; // APickUpWrapperActor::bCanBePickUp
    inline constexpr uintptr_t bHasBeenPickedUp = 0x0615; // APickUpWrapperActor::bHasBeenPickedUp
    inline constexpr uintptr_t PickUpItemId     = 0x0758; // APickUpWrapperActor::ItemId

    // BatchPickupWrapperActor (Classic Match batched ground loot, verified from dump)
    inline constexpr uintptr_t BatchDefineIDs   = 0x04C0; // TArray<FItemDefineID> (stride 0x18, TypeSpecificID @ +0x04)
    inline constexpr uintptr_t BatchTransforms  = 0x04E0; // TArray<FTransform> (stride 0x30)
    inline constexpr uintptr_t BatchHiddenFlags = 0x0510; // TArray<uint8_t> (stride 1, !=0 means picked up/hidden)
}
