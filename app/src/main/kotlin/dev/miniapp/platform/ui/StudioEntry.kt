package dev.miniapp.platform.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.navigation.NavController
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.miniapp.studio.LocalDraftLine
import dev.miniapp.studio.Studio
import dev.miniapp.studio.StudioScreen
import javax.inject.Inject

@HiltViewModel
class StudioHolder @Inject constructor(val studio: Studio) : ViewModel()

@Composable
fun StudioEntry(projectKey: String, navigation: NavController, holder: StudioHolder = hiltViewModel()) =
    CompositionLocalProvider(LocalDraftLine provides LocalPlatformColors.current.draftLine) {
        StudioScreen(
            holder.studio,
            projectKey,
            onBack = { navigation.popBackStack() },
            onOpenApp = { navigation.open(AppRoute(it)) },
        )
    }
