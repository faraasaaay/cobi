// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_copy_logs
import com.mocharealm.bell.resources.settings_debug_logs_copied
import com.mocharealm.bell.resources.settings_export_diagnostics
import com.mocharealm.bell.resources.settings_export_diagnostics_failed
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun DiagnosticExportAction(reporter: DiagnosticReporter) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(Res.string.settings_export_diagnostics)
    val failed = stringResource(Res.string.settings_export_diagnostics_failed)
    SettingsListRow(
        title = title,
        showTopSeparator = false,
        showDisclosure = false,
        onClick = {
            scope.launch {
                try {
                    val archive = withContext(Dispatchers.IO) { reporter.createArchive() }
                    check(archive.isNotEmpty())
                    val file = File(context.cacheDir, "diagnostics/Bell-diagnostics.zip")
                    withContext(Dispatchers.IO) {
                        file.parentFile?.mkdirs()
                        file.writeBytes(archive)
                    }
                    val uri =
                        FileProvider.getUriForFile(
                            context,
                            "${context.packageName}.diagnostics",
                            file,
                        )
                    val send =
                        Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newUri(context.contentResolver, title, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                    context.startActivity(Intent.createChooser(send, title))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reporter.record(DiagnosticCode.DiagnosticExportFailure, e::class.simpleName)
                    Toast.makeText(context, failed, Toast.LENGTH_LONG).show()
                }
            }
        },
    )
}

@Composable
internal actual fun CopyDebugLogsAction(logsText: String) {
    val context = LocalContext.current
    val label = stringResource(Res.string.settings_copy_logs)
    val copied = stringResource(Res.string.settings_debug_logs_copied)
    SettingsListRow(
        title = label,
        enabled = logsText.isNotBlank(),
        showTopSeparator = false,
        showDisclosure = false,
        onClick = {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(ClipData.newPlainText(label, logsText))
            Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
        },
    )
}
