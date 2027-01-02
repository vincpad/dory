package io.github.vincpad.farouk.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.vincpad.farouk.BuildConfig
import io.github.vincpad.farouk.R
import io.github.vincpad.farouk.domain.LocalNetwork

@Composable
fun LoginScreen(vm: AppViewModel) {
    var server by rememberSaveable { mutableStateOf(BuildConfig.DEFAULT_SERVER) }
    // Debug builds prefill the dev seed account; release builds leave them empty.
    var email by rememberSaveable { mutableStateOf(BuildConfig.DEV_EMAIL) }
    var password by rememberSaveable { mutableStateOf(BuildConfig.DEV_PASSWORD) }
    val error by vm.error.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val submit = {
        vm.login(
            server,
            email,
            password,
        ) { e -> context.getString(if (e.unreachable) R.string.login_unreachable else R.string.login_failed) }
    }
    // Android 17+: a server on the local network needs ACCESS_LOCAL_NETWORK.
    val askLocalNetwork =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { submit() }
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(
            server,
            { server = it },
            label = { Text(stringResource(R.string.login_server)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth().testTag("login-server"),
        )
        OutlinedTextField(
            email,
            { email = it },
            label = { Text(stringResource(R.string.login_email)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth().testTag("login-email"),
        )
        OutlinedTextField(
            password,
            { password = it },
            label = { Text(stringResource(R.string.login_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().testTag("login-password"),
        )
        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Button(
            onClick = {
                if (needsLocalNetworkPermission(context, server)) askLocalNetwork.launch(LocalNetwork.PERMISSION) else submit()
            },
            enabled = !busy && email.isNotBlank() && password.isNotBlank(),
            modifier = Modifier.fillMaxWidth().testTag("login-submit"),
        ) { Text(stringResource(R.string.login_submit)) }
    }
}

fun needsLocalNetworkPermission(
    context: Context,
    server: String,
): Boolean =
    Build.VERSION.SDK_INT >= LocalNetwork.SINCE_SDK &&
        LocalNetwork.isLocal(server) &&
        context.checkSelfPermission(LocalNetwork.PERMISSION) != PackageManager.PERMISSION_GRANTED
