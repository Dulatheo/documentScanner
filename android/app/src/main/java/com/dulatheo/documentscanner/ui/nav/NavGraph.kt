package com.dulatheo.documentscanner.ui.nav

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.dulatheo.documentscanner.R
import com.dulatheo.documentscanner.ui.camera.CameraScreen
import com.dulatheo.documentscanner.data.DraftPage
import com.dulatheo.documentscanner.ui.camera.ScanSessionViewModel
import com.dulatheo.documentscanner.ui.components.ToastState
import com.dulatheo.documentscanner.service.PremiumManager
import com.dulatheo.documentscanner.ui.edit.EditScreen
import com.dulatheo.documentscanner.ui.edit.EditViewModel
import com.dulatheo.documentscanner.ui.home.HomeScreen
import com.dulatheo.documentscanner.ui.home.HomeViewModel
import com.dulatheo.documentscanner.ui.licenses.LicensesScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State machine per DESIGN_SPEC.md §4: home → camera → edit →
 * (export sheet → share) → home, and home → edit (re-edit an existing
 * document) → (export sheet → share) → home. There's no separate
 * Document Viewer screen — viewing/editing a saved document reopens the
 * same Edit screen a fresh capture uses, seeded from that document
 * (`ScanSessionViewModel.startExistingSession`), with Export in place of
 * Save in its top bar.
 *
 * [ScanSessionViewModel] is Activity-scoped (obtained once, shared by the
 * Camera and Edit destinations) since there is only ever one in-progress
 * capture/re-edit session in flight at a time.
 */
private const val ROUTE_HOME = "home"
private const val ROUTE_CAMERA = "camera"
private const val ROUTE_EDIT = "edit"
private const val ROUTE_LICENSES = "licenses"

@Composable
fun AppNavGraph(factory: AppViewModelFactory, toast: ToastState, premiumManager: PremiumManager) {
    val navController = rememberNavController()
    val scanSession: ScanSessionViewModel = viewModel(factory = factory)

    NavHost(navController = navController, startDestination = ROUTE_HOME) {
        composable(ROUTE_HOME) {
            val homeViewModel: HomeViewModel = viewModel(factory = factory)
            val scope = rememberCoroutineScope()
            val addedFromGalleryToast = stringResource(R.string.toast_added_from_gallery)
            // Gallery import straight from Home (parity with iOS), bypassing
            // the ML Kit scanner: picked photos start uncropped, the same way
            // the scanner hands over its own pages.
            val galleryLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20)
            ) { uris ->
                if (uris.isEmpty()) return@rememberLauncherForActivityResult
                scope.launch {
                    val storage = scanSession.imageStorage
                    val draftPages = withContext(Dispatchers.IO) {
                        uris.map { uri ->
                            val original = storage.importFromUri(uri)
                            val working = storage.duplicate(original)
                            DraftPage(imagePath = working, originalImagePath = original)
                        }
                    }
                    scanSession.startSession(draftPages)
                    toast.show(addedFromGalleryToast)
                    navController.navigate(ROUTE_EDIT)
                }
            }
            HomeScreen(
                viewModel = homeViewModel,
                onOpenDocument = { document ->
                    scanSession.startExistingSession(document)
                    navController.navigate(ROUTE_EDIT)
                },
                onScan = { navController.navigate(ROUTE_CAMERA) },
                onImportFromGallery = {
                    galleryLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    )
                },
                onOpenLicenses = { navController.navigate(ROUTE_LICENSES) },
                premiumManager = premiumManager,
                toast = toast,
            )
        }

        composable(ROUTE_LICENSES) {
            LicensesScreen(onBack = { navController.popBackStack() })
        }

        composable(ROUTE_CAMERA) {
            CameraScreen(
                scanSession = scanSession,
                onCaptured = {
                    navController.navigate(ROUTE_EDIT) {
                        popUpTo(ROUTE_CAMERA) { inclusive = true }
                    }
                },
                onCancelled = { navController.popBackStack() },
            )
        }

        composable(ROUTE_EDIT) {
            val editViewModel: EditViewModel = viewModel(factory = factory)
            EditScreen(
                scanSession = scanSession,
                editViewModel = editViewModel,
                toast = toast,
                onCancel = {
                    navController.popBackStack(ROUTE_HOME, inclusive = false)
                },
                // Saving/exporting now happens entirely within EditScreen
                // itself (its own export sheet, whose dismissal navigates
                // home) — this hook is unused for navigation today, kept
                // only in case a future caller needs to react to it.
                onSaved = {},
            )
        }
    }
}
