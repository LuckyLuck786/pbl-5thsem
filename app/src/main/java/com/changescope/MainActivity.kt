package com.changescope

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import com.changescope.ui.AppViewModel
import com.changescope.ui.Screen
import com.changescope.ui.analysis.AnalysisScreen
import com.changescope.ui.analysis.NewAnalysisScreen
import com.changescope.ui.dashboard.DashboardScreen
import com.changescope.ui.dashboard.RegisterScreen
import com.changescope.ui.evaluation.EvaluationScreen
import com.changescope.ui.history.HistoryScreen
import com.changescope.ui.legal.AboutScreen
import com.changescope.ui.legal.PrivacyScreen
import com.changescope.ui.legal.TermsScreen
import com.changescope.ui.theme.ChangeScopeTheme

class MainActivity : ComponentActivity() {
    private val vm: AppViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ChangeScopeTheme { App(vm) } }
    }
}

@Composable
fun App(vm: AppViewModel) {
    BackHandler(enabled = vm.stack.size > 1) { vm.back() }
    when (val s = vm.screen) {
        Screen.Dashboard -> DashboardScreen(vm)
        Screen.Register -> RegisterScreen(vm)
        is Screen.NewAnalysis -> NewAnalysisScreen(vm, s)
        is Screen.Analysis -> AnalysisScreen(vm, s.id)
        Screen.History -> HistoryScreen(vm)
        is Screen.Evaluate -> EvaluationScreen(vm, s.projectId)
        Screen.About -> AboutScreen(vm)
        Screen.Terms -> TermsScreen(vm)
        Screen.Privacy -> PrivacyScreen(vm)
    }
}
