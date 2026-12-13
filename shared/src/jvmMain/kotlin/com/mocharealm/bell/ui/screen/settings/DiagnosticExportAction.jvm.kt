// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_copy_logs
import com.mocharealm.bell.resources.settings_export_diagnostics
import com.mocharealm.bell.resources.settings_export_diagnostics_failed
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun DiagnosticExportAction(reporter: DiagnosticReporter) {
    val scope = rememberCoroutineScope()
    var failed by remember { mutableStateOf(false) }
    val title = stringResource(Res.string.settings_export_diagnostics)
    val failureText = stringResource(Res.string.settings_export_diagnostics_failed)
    Column {
        SettingsListRow(
            title = title,
            showTopSeparator = false,
            showDisclosure = false,
            onClick = {
                val chooser =
                    JFileChooser().apply {
                        dialogTitle = title
                        dialogType = JFileChooser.SAVE_DIALOG
                        selectedFile = File("Bell-diagnostics.zip")
                        fileFilter = FileNameExtensionFilter("ZIP archive", "zip")
                    }
                if (chooser.showSaveDialog(null) == JFileChooser.APPROVE_OPTION) {
                    val target = chooser.selectedFile
                    scope.launch {
                        try {
                            val archive = withContext(Dispatchers.IO) { reporter.createArchive() }
                            check(archive.isNotEmpty())
                            withContext(Dispatchers.IO) {
                                val destination =
                                    if (target.extension.equals("zip", ignoreCase = true)) target
                                    else File(target.parentFile, "${target.name}.zip")
                                destination.writeBytes(archive)
                            }
                            failed = false
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            reporter.record(
                                DiagnosticCode.DiagnosticExportFailure,
                                e::class.simpleName,
                            )
                            failed = true
                        }
                    }
                }
            },
        )
        if (failed) Text(failureText)
    }
}

@Composable
internal actual fun CopyDebugLogsAction(logsText: String) {
    val label = stringResource(Res.string.settings_copy_logs)
    SettingsListRow(
        title = label,
        enabled = logsText.isNotBlank(),
        showTopSeparator = false,
        showDisclosure = false,
        onClick = {
            runCatching {
                Toolkit.getDefaultToolkit()
                    .systemClipboard
                    .setContents(StringSelection(logsText), null)
            }
        },
    )
}
