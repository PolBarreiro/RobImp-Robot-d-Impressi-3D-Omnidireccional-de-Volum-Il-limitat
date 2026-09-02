package com.polbarreiro.aicallanswer.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            AiCallAnswerTheme {
                val model: MainViewModel = viewModel()
                var permissionsGranted by remember {
                    mutableStateOf(hasAllPermissions(this))
                }

                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions(),
                ) { permissionsGranted = hasAllPermissions(this) }

                val roleLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.StartActivityForResult(),
                ) { /* Nothing to do - the home screen re-reads the role on recomposition. */ }

                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri: Uri? -> uri?.let(model::importModel) }

                HomeScreen(
                    model = model,
                    permissionsGranted = permissionsGranted,
                    onRequestPermissions = {
                        permissionLauncher.launch(requiredPermissions().toTypedArray())
                    },
                    onRequestScreeningRole = {
                        screeningRoleIntent()?.let(roleLauncher::launch)
                    },
                    onImportModel = {
                        // .task is not a registered MIME type, so the picker is opened
                        // wide and the repository validates what comes back.
                        importLauncher.launch(arrayOf("*/*"))
                    },
                    onOpenUrl = { url -> openUrl(url) },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val app = application as com.polbarreiro.aicallanswer.AiCallAnswerApp
        // The download service and the file picker both change model state from
        // outside the composition.
        app.modelRepository.refresh()
        // Opening the app is a natural moment to pick up the day's spam lists;
        // this is a no-op until the day is up.
        app.refreshSpamListsInBackground()
    }

    private fun openUrl(url: String) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }
    }

    private fun screeningRoleIntent(): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val roleManager = getSystemService(RoleManager::class.java) ?: return null
        if (!roleManager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) return null
        return roleManager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING)
    }

    companion object {
        fun requiredPermissions(): List<String> = buildList {
            add(Manifest.permission.READ_PHONE_STATE)
            add(Manifest.permission.ANSWER_PHONE_CALLS)
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        fun hasAllPermissions(context: Context): Boolean = requiredPermissions().all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }

        fun missingPermissions(context: Context): List<String> = requiredPermissions().filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
    }
}
