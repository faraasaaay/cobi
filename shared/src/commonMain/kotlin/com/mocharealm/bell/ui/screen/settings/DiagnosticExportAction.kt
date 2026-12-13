// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import com.mocharealm.bell.domain.repository.DiagnosticReporter

@Composable internal expect fun DiagnosticExportAction(reporter: DiagnosticReporter)

@Composable internal expect fun CopyDebugLogsAction(logsText: String)
