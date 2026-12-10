/*
 * Copyright 2025 - 2026 PICO. All rights reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.pico.spatial.sample.spatialmesh.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.AnchorComponent
import com.pico.spatial.core.ecs.AnchorEntity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.ecs.anchor.AnchorTarget
import com.pico.spatial.core.ecs.event.CollisionEvents
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.sample.spatialmesh.R
import com.pico.spatial.sample.spatialmesh.data.AudioRepository
import com.pico.spatial.sample.spatialmesh.ecs.components.ShooterComponent
import com.pico.spatial.sample.spatialmesh.ecs.entities.InteractionReceiver
import com.pico.spatial.sample.spatialmesh.ecs.systems.AmmoSystem
import com.pico.spatial.sample.spatialmesh.ecs.systems.ShooterSystem
import com.pico.spatial.sample.spatialmesh.manager.AmmoManager
import com.pico.spatial.sample.spatialmesh.manager.GameplayManager
import com.pico.spatial.sample.spatialmesh.manager.MeshScanManager
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDTrackingData
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.foundation.dsl.registerSystem
import com.pico.spatial.ui.foundation.dsl.unregisterSystem
import com.pico.spatial.ui.foundation.gesture.TargetEntity
import com.pico.spatial.ui.foundation.gesture.detectSpatialTapGesture
import com.pico.spatial.ui.platform.LocalSpatialContainerStateManager
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext

private const val TAG = "GameScene"
private const val SPATIAL_DATA_PERMISSION = "com.picovr.permission.SPATIAL_DATA"
private const val ENTITY_NAME_CAMERA_TARGET = "CameraTarget"
private const val ENTITY_NAME_CONTROL_BUTTON = "control_button"
private val VECTOR_CAMERA_OFFSET = Vector3(0f, -0.15f, -0.6f)
private val VECTOR_BUTTON_POSITION = Vector3(0f, -0.08f, 0f)

private enum class PermissionPrompt {
    Pending,
    Showing,
    Idle,
}

@Composable
fun MainStage() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val stageFocused by LocalSpatialContainerStateManager.current.isFocused
    var restartKey by remember { mutableIntStateOf(0) }
    var hasPaused by remember { mutableStateOf(false) }
    var spatialDataGranted by remember(context) { mutableStateOf(hasSpatialDataPermission(context)) }
    var permissionPrompt by rememberSaveable {
        mutableStateOf(if (spatialDataGranted) PermissionPrompt.Idle else PermissionPrompt.Pending)
    }
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            spatialDataGranted = granted
            permissionPrompt = PermissionPrompt.Idle
        }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> hasPaused = true
                Lifecycle.Event.ON_RESUME -> {
                    spatialDataGranted = hasSpatialDataPermission(context)
                    if (hasPaused) {
                        hasPaused = false
                        restartKey += 1
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    key(restartKey) {
        MainStageContent(
            spatialDataGranted = spatialDataGranted,
            acceptsShootingInput = stageFocused && permissionPrompt == PermissionPrompt.Idle,
            requestSpatialData = { permissionPrompt = PermissionPrompt.Pending },
        )
    }

    // Detach the game's input target before opening the system permission UI.
    LaunchedEffect(permissionPrompt, stageFocused) {
        if (permissionPrompt == PermissionPrompt.Pending && stageFocused) {
            val alreadyGranted = hasSpatialDataPermission(context)
            if (alreadyGranted) {
                spatialDataGranted = true
                permissionPrompt = PermissionPrompt.Idle
            } else {
                permissionPrompt = PermissionPrompt.Showing
                permissionLauncher.launch(SPATIAL_DATA_PERMISSION)
            }
        }
    }
}

private fun hasSpatialDataPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, SPATIAL_DATA_PERMISSION) ==
        PackageManager.PERMISSION_GRANTED

@Composable
private fun MainStageContent(
    spatialDataGranted: Boolean,
    acceptsShootingInput: Boolean,
    requestSpatialData: () -> Unit,
) {
    val context = LocalContext.current
    val gameViewModel: GameViewModel = viewModel()
    val score by gameViewModel.score.collectAsState()
    val showTip by gameViewModel.showTip.collectAsState()

    // Connect the UI ViewModel to ECS systems (and clean it up on dispose).
    DisposableEffect(gameViewModel) {
        GameUIBridge.viewModel = gameViewModel
        onDispose {
            if (GameUIBridge.viewModel === gameViewModel) {
                GameUIBridge.viewModel = null
            }
        }
    }

    val isSpatialEmulator = gameViewModel.isSpatialEmulator

    // Use an interaction receiver to detect spatial tap gestures on device.
    // Must be remembered to avoid creating a new Entity on every recomposition.
    val interactionReceiver =
        remember(isSpatialEmulator) { if (!isSpatialEmulator) InteractionReceiver() else null }

    val hmdTrackingProvider = remember { HMDTrackingProvider() }
    val shooterComponent = remember { ShooterComponent() }

    val cameraTarget =
        remember(shooterComponent) {
            AnchorEntity(AnchorTarget.createCameraTarget()).apply {
                setName(ENTITY_NAME_CAMERA_TARGET)
                components[AnchorComponent::class.java]?.apply {
                    positionOffset = VECTOR_CAMERA_OFFSET
                }
                addChild(
                    GameplayManager.shooter.apply {
                        components.set(shooterComponent)
                    }
                )
            }
        }

    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(cameraTarget, interactionReceiver, acceptsShootingInput) {
        if (interactionReceiver != null && acceptsShootingInput) {
            cameraTarget.addChild(interactionReceiver)
            onDispose {
                cameraTarget.removeChild(interactionReceiver)
                shooterComponent.canFire = false
            }
        } else {
            onDispose {}
        }
    }

    DisposableEffect(spatialDataGranted) {
        if (spatialDataGranted) MeshScanManager.subscribeMeshAnchorUpdate()
        onDispose {
            if (spatialDataGranted) MeshScanManager.unsubscribeMeshAnchorUpdate()
        }
    }

    LaunchedEffect(Unit) {
        val headPoseListener = DataProvider.DataListener<HMDTrackingData> { data ->
            shooterComponent.updateHeadPose(data.hmdPose, SystemClock.elapsedRealtime())
        }
        try {
            // If any init step fails, throw to make the failure visible.
            AmmoManager.initialize()
            registerSystem<AmmoSystem>()
            hmdTrackingProvider.addListener(headPoseListener)
            hmdTrackingProvider.start()
            registerSystem<ShooterSystem>()
            AudioRepository.playBGM()

            // Keep this effect alive until the composable leaves the composition.
            // When it's cancelled, we run cleanup in the finally block.
            awaitCancellation()
        } catch (t: Throwable) {
            Log.e(TAG, "[init] failed", t)
            throw t
        } finally {
            withContext(NonCancellable) {
                // Reverse-order cleanup; don't let one failure block the rest.
                runCatching { unregisterSystem<ShooterSystem>() }
                    .onFailure { e ->
                        Log.e(TAG, "[cleanup] unregisterSystem<ShooterSystem> failed", e)
                    }
                hmdTrackingProvider.removeListener(headPoseListener)
                runCatching { hmdTrackingProvider.stop() }
                    .onFailure { e -> Log.e(TAG, "[cleanup] hmdTrackingProvider.stop failed", e) }
                runCatching { unregisterSystem<AmmoSystem>() }
                    .onFailure { e ->
                        Log.e(TAG, "[cleanup] unregisterSystem<AmmoSystem> failed", e)
                    }
                runCatching { GameplayManager.clear() }
                    .onFailure { e -> Log.e(TAG, "[cleanup] GameplayManager.clear failed", e) }
                runCatching { AudioRepository.stopBGM() }
                    .onFailure { e -> Log.e(TAG, "[cleanup] AudioRepository.stopBGM failed", e) }
                runCatching { gameViewModel.reset() }
                    .onFailure { e -> Log.e(TAG, "[cleanup] gameViewModel.reset failed", e) }
            }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                AudioRepository.pauseBGM()
            } else if (event == Lifecycle.Event.ON_RESUME) {
                AudioRepository.playBGM()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    SpatialView(
        modifier =
            Modifier.pointerInput(interactionReceiver, context, acceptsShootingInput) {
                val receiver = interactionReceiver ?: return@pointerInput
                if (acceptsShootingInput) {
                    detectSpatialTapGesture(context, TargetEntity.hit(receiver)) {
                        GameplayManager.markAsReadyToFire()
                        gameViewModel.hideTip()
                    }
                }
            },
        initial = { content, attachments ->
            setupSceneEntities(content, attachments, cameraTarget)

            // Collision.Enter event
            content.subscribe(eventType = CollisionEvents.Enter::class.java) { collision ->
                val entityA = collision.entityA ?: return@subscribe
                val entityB = collision.entityB ?: return@subscribe
                GameplayManager.onHit(entityA, entityB, collision.position)
            }
        },
        attachments = {
            AttachmentPanel(id = ENTITY_NAME_CONTROL_BUTTON) {
                GameUIOverlay(
                    score = score,
                    showTip = showTip,
                    isSpatialEmulator = isSpatialEmulator,
                    acceptsShootingInput = acceptsShootingInput,
                    spatialDataGranted = spatialDataGranted,
                    requestSpatialData = requestSpatialData,
                    onEmulatorFire = {
                        GameplayManager.markAsReadyToFire()
                        gameViewModel.hideTip()
                    }
                )
            }
        }
    )
}

@Composable
private fun GameUIOverlay(
    score: Int,
    showTip: Boolean,
    isSpatialEmulator: Boolean,
    acceptsShootingInput: Boolean,
    spatialDataGranted: Boolean,
    requestSpatialData: () -> Unit,
    onEmulatorFire: () -> Unit,
) {
    // UI overlay for tip and score
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!spatialDataGranted) {
            Button(onClick = requestSpatialData, enabled = acceptsShootingInput) {
                Text(stringResource(R.string.allow_spatial_data), fontSize = 16.sp)
            }
        }
        if (isSpatialEmulator) {
            Button(onClick = onEmulatorFire, enabled = acceptsShootingInput) {
                Text(stringResource(R.string.click_to_fire), fontSize = 16.sp)
            }
        }
        Text(
            text = stringResource(R.string.score_format, score),
            color = Color.White,
            fontSize = 16.sp,
        )
        if (!isSpatialEmulator && showTip) {
            Text(
                text = stringResource(R.string.fire_tip),
                color = Color.White,
                fontSize = 16.sp,
            )
        }
    }
}

private fun setupSceneEntities(
    content: SpatialViewContent,
    attachments: SpatialViewAttachments,
    cameraTarget: AnchorEntity
) {
    content.addEntity(AudioRepository.root)
    content.addEntity(GameplayManager.ground)
    content.addEntity(MeshScanManager.root)
    content.addEntity(cameraTarget)
    attachments.entity(ENTITY_NAME_CONTROL_BUTTON)?.apply {
        setName(ENTITY_NAME_CONTROL_BUTTON)
        components[TransformComponent::class.java]?.apply { position = VECTOR_BUTTON_POSITION }
        cameraTarget.addChild(this)
    }
}
