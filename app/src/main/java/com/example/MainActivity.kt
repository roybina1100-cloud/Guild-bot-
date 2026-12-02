package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.admin.AdminPanelScreen
import com.example.ui.admin.AdminViewModel
import com.example.ui.auth.CredentialAuthHelper
import com.example.ui.auth.CredentialAuthHelper.findActivity
import com.example.ui.console.TermHostScreen
import com.example.ui.console.TermHostViewModel
import com.example.ui.theme.SRTermHostTheme
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            SRTermHostTheme {
                SRTermHostRoot()
            }
        }
    }
}

@Composable
private fun SRTermHostRoot() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val auth = remember { FirebaseAuth.getInstance() }

    var currentUser by remember { mutableStateOf<FirebaseUser?>(auth.currentUser) }
    var adminAuthBusy by remember { mutableStateOf(false) }
    var adminAuthError by remember { mutableStateOf<String?>(null) }
    var showAdminScreen by rememberSaveable { mutableStateOf(false) }

    val notificationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    DisposableEffect(auth) {
        val listener = FirebaseAuth.AuthStateListener { fb ->
            currentUser = fb.currentUser
        }
        auth.addAuthStateListener(listener)
        onDispose { auth.removeAuthStateListener(listener) }
    }

    val consoleVm: TermHostViewModel = viewModel(
        key = "console_guest_session",
        factory = TermHostViewModel.Factory(context)
    )

    LaunchedEffect(showAdminScreen) {
        if (showAdminScreen && currentUser == null) {
            val activity = context.findActivity()
            if (activity != null) {
                adminAuthBusy = true
                CredentialAuthHelper.attemptAutoSignIn(activity).onSuccess { user ->
                    currentUser = user
                }
                adminAuthBusy = false
            }
        }
    }

    if (showAdminScreen) {
        val activeUser = currentUser
        val adminUid = activeUser?.uid.orEmpty()
        val adminEmail = activeUser?.email
        val emailVerified = activeUser?.isEmailVerified ?: false
        val vmKey = "admin_${adminUid.ifBlank { "guest" }}"

        val adminVm: AdminViewModel = viewModel(
            key = vmKey,
            factory = AdminViewModel.Factory(
                context = context,
                adminUid = adminUid,
                adminEmail = adminEmail,
                emailVerified = emailVerified
            )
        )

        AdminPanelScreen(
            viewModel = adminVm,
            userEmail = adminEmail,
            isAuthBusy = adminAuthBusy,
            authError = adminAuthError,
            onSignInAdminClick = {
                val activity = context.findActivity()
                if (activity != null) {
                    scope.launch {
                        adminAuthBusy = true
                        adminAuthError = null
                        val res = CredentialAuthHelper.signInWithGoogle(activity)
                        res.onSuccess { user ->
                            currentUser = user
                        }.onFailure { err ->
                            adminAuthError = err.localizedMessage ?: "Google Sign-In failed."
                        }
                        adminAuthBusy = false
                    }
                }
            },
            onSignOutAdminClick = {
                scope.launch {
                    CredentialAuthHelper.signOut(context)
                    currentUser = null
                    adminAuthError = null
                }
            },
            onBack = { showAdminScreen = false }
        )
    } else {
        TermHostScreen(
            viewModel = consoleVm,
            userEmail = currentUser?.email,
            onOpenAdminPanel = { showAdminScreen = true },
            onSignOut = {
                scope.launch {
                    CredentialAuthHelper.signOut(context)
                    currentUser = null
                }
            }
        )
    }
}
