package dev.musictv.auth.ui

import androidx.compose.runtime.Composable
import androidx.tv.material3.Text

/** PLACEHOLDER – implemented by the auth work package. Calls [onDone] after a successful login or when the user goes back. */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    Text("Login")
}

/** PLACEHOLDER – shows the signed-in account (name, photo), "Sign out" and a "Sign in" button that calls [onLogin]. */
@Composable
fun AccountScreen(onLogin: () -> Unit) {
    Text("Account")
}
