package io.github.lazydroidhost.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.lazydroidhost.app.HostApp
import io.github.lazydroidhost.app.program.ProgramSetting
import io.github.lazydroidhost.app.site.HostedSite
import io.github.lazydroidhost.design.Choice
import io.github.lazydroidhost.design.Muted
import io.github.lazydroidhost.design.Section
import io.github.lazydroidhost.design.SwitchRow
import io.github.lazydroidhost.design.Symbol
import io.github.lazydroidhost.design.Wrong

/** The form for what a web app wants to know. Shows nothing if it doesn't want to know anything. */
@Composable
internal fun AppSettingsCard(app: HostApp, site: HostedSite) {
    val status by site.deployer.status.collectAsStateWithLifecycle()
    val all by app.sites.values.all.collectAsStateWithLifecycle()
    val asked = remember(status, all) { app.sites.asked(site.id) } ?: return
    if (asked.settings.any { it.isSecret }) KeepScreenPrivate()
    // Only until it's saved, and never in the saved state of the screen: some of it is secret.
    val typed = remember(asked.version.folder) { mutableStateMapOf<String, String>() }
    var problem by remember { mutableStateOf<String?>(null) }
    val focus = LocalFocusManager.current
    val fits = asked.settings.all { one -> typed[one.name]?.let(one::problem) == null }

    fun save() {
        focus.clearFocus()
        problem = runCatching { app.sites.fillIn(site.id, typed.toMap()) }.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }
        if (problem == null) typed.clear()
    }
    Section("Settings of the web app", Symbol.SETTINGS) {
        Muted(
            if (asked.waiting) "${asked.version.tag} needs them before it can go live. Until then, everything stays as it is."
            else "The web app asks for them. They're encrypted on this phone. When you save, it starts again.",
        )
        for (setting in asked.settings) key(setting.name) {
            Field(setting, typed[setting.name], asked.values[setting.name], setting.name in asked.filled) { typed[setting.name] = it }
        }
        problem?.let { Wrong(it) }
        Button(enabled = typed.isNotEmpty() && fits, onClick = ::save) { Text("Save") }
    }
}

/** [typed] is null until the user changes something. */
@Composable
private fun Field(setting: ProgramSetting, typed: String?, value: String?, filled: Boolean, type: (String) -> Unit) {
    val label = setting.label + if (setting.required && value == null) " (needed)" else ""
    val wrong = typed?.let(setting::problem)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        when (setting.type) {
            ProgramSetting.SWITCH -> SwitchRow(label, setting.help.orEmpty(), (typed ?: value) == "true") { type("$it") }
            ProgramSetting.CHOICE -> {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                setting.help?.let { Muted(it) }
                Column(Modifier.selectableGroup()) {
                    for (one in setting.choices) Choice(one, selected = one == (typed?.ifEmpty { null } ?: value)) { type(one) }
                }
            }
            else -> {
                OutlinedTextField(
                    // What is secret isn't shown again, not even its length.
                    value = typed ?: if (setting.isSecret) "" else value.orEmpty(),
                    onValueChange = type,
                    label = { Text(label) },
                    placeholder = { if (setting.isSecret && filled) Text("Type to replace it") },
                    isError = wrong != null,
                    supportingText = (wrong ?: setting.help)?.let { { Text(it) } },
                    singleLine = true,
                    visualTransformation = if (setting.isSecret) PasswordVisualTransformation() else VisualTransformation.None,
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = !setting.isSecret && setting.type == ProgramSetting.TEXT,
                        keyboardType = when {
                            setting.isSecret -> KeyboardType.Password
                            setting.type == ProgramSetting.NUMBER -> KeyboardType.Decimal
                            else -> KeyboardType.Text
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (setting.isSecret && filled) when {
                    typed == "" -> Muted(if (setting.generate) "When you save, this phone makes up a new one." else "It's removed when you save.")
                    typed != null -> Unit
                    setting.generate -> {
                        Muted("Saved. This phone made it up, unless you typed one.")
                        TextButton(onClick = { type("") }) { Text("Make up a new one") }
                    }
                    else -> {
                        Muted("Saved.")
                        if (!setting.required) TextButton(onClick = { type("") }) { Text("Remove it") }
                    }
                }
            }
        }
    }
}
