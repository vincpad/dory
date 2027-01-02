package io.github.vincpad.farouk

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.time.LocalDate
import java.time.ZoneId

/**
 * Against the dev stack (make dev) through 10.0.2.2, with a throw-away user
 * created by scripts/android-it.sh (instrumentation args: email, password).
 * Plan, phase 6: log in, a task created "on the web" appears, it is completed
 * offline, the network comes back and the server records the completion.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class SyncEndToEndTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private val args = InstrumentationRegistry.getArguments()
    private val server = args.getString("server") ?: "http://10.0.2.2:8090"
    private val email = args.getString("email") ?: error("missing -e email")
    private val password = args.getString("password") ?: error("missing -e password")

    private fun shell(command: String) {
        val pfd = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        android.os.ParcelFileDescriptor
            .AutoCloseInputStream(pfd)
            .use { it.readBytes() }
    }

    private fun http(
        method: String,
        path: String,
        token: String = "",
        body: JSONObject? = null,
    ): JSONObject {
        val c = URI(server + path).toURL().openConnection() as HttpURLConnection
        c.requestMethod = method
        c.setRequestProperty("Content-Type", "application/json")
        if (token.isNotEmpty()) c.setRequestProperty("Authorization", token)
        if (body != null) {
            c.doOutput = true
            c.outputStream.use { it.write(body.toString().toByteArray()) }
        }
        val text = (if (c.responseCode < 300) c.inputStream else c.errorStream).bufferedReader().readText()
        check(c.responseCode < 300) { "$method $path: ${c.responseCode} $text" }
        return JSONObject(text)
    }

    private fun waitFor(
        timeoutMs: Long = 30_000,
        condition: () -> Boolean,
    ) {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (runCatching(condition).getOrDefault(false)) return
            Thread.sleep(500)
        }
        error("condition not met in $timeoutMs ms")
    }

    private fun syncNow() {
        compose.onNodeWithContentDescription("Plus").performClick()
        compose.onNodeWithText("Synchroniser").performClick()
    }

    @Test
    fun webTaskAppearsThenIsCompletedOffline() {
        // 1. Log in (ACCESS_LOCAL_NETWORK is pre-granted by the script).
        compose.onNodeWithTag("login-email").performTextInput(email)
        compose.onNodeWithTag("login-password").performTextInput(password)
        compose.onNodeWithTag("login-submit").performClick()
        compose.waitUntilAtLeastOneExists(hasText("Projets"), 30_000)

        // 2. A task created on the web (REST API) for today.
        val token =
            http(
                "POST",
                "/api/collections/users/auth-with-password",
                body = JSONObject().put("identity", email).put("password", password),
            ).getString("token")
        val userId = http("POST", "/api/collections/users/auth-refresh", token).getJSONObject("record").getString("id")
        val filter = URLEncoder.encode("user_id=\"$userId\" && project_id.is_inbox=true && space_id.name=\"Perso\"", "UTF-8")
        val inbox =
            http(
                "GET",
                "/api/collections/project_members/records?filter=$filter",
                token,
            ).getJSONArray("items").getJSONObject(0).getString("project_id")
        val title = "Créée sur le web ${System.currentTimeMillis() % 100000}"
        val today = LocalDate.now(ZoneId.of("Europe/Paris")).toString()
        val taskId =
            http(
                "POST",
                "/api/collections/tasks/records",
                token,
                JSONObject().put("project_id", inbox).put("title", title).put("due_date", today),
            ).getString("id")

        syncNow()
        compose.waitUntilAtLeastOneExists(hasText(title), 30_000)

        // 3. Offline: Wi-Fi and mobile data off, complete it on the phone.
        shell("svc wifi disable")
        shell("svc data disable")
        try {
            Thread.sleep(2_000)
            compose.onNodeWithContentDescription("Terminer « $title »").performClick()
            compose.waitUntilDoesNotExist(hasText(title), 10_000)
            compose.waitUntilAtLeastOneExists(hasTestTag("pending"), 10_000)
        } finally {
            // 4. Back online: WorkManager runs the pending sync by itself.
            shell("svc wifi enable")
            shell("svc data enable")
        }

        waitFor(60_000) { http("GET", "/api/collections/tasks/records/$taskId", token).getString("status") == "done" }
        val completions =
            http("GET", "/api/collections/completions/records?filter=" + URLEncoder.encode("task_id=\"$taskId\"", "UTF-8"), token)
                .getJSONArray("items")
        assertEquals(1, completions.length())
        assertEquals(today, completions.getJSONObject(0).getString("occurrence_date"))
        compose.waitUntilDoesNotExist(hasTestTag("pending"), 30_000)
    }
}
