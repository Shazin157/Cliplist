package com.cliplist.app

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.Composable
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.cliplist.app.ui.chat.ChatScreen
import com.cliplist.app.ui.detail.DetailScreen
import com.cliplist.app.ui.main.MainScreen
import com.cliplist.app.ui.main.MainScreenViewModel
import com.cliplist.app.ui.settings.SettingsScreen

@Composable
fun MainNavigation() {
  val backStack = rememberNavBackStack(Main)
  val mainViewModel: MainScreenViewModel = viewModel()

  val forwardEnter =
    slideInHorizontally(
      animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
      initialOffsetX = { fullWidth -> fullWidth },
    ) + fadeIn(animationSpec = tween(durationMillis = 220))

  val forwardExit =
    slideOutHorizontally(
      animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
      targetOffsetX = { fullWidth -> -fullWidth / 4 },
    ) + fadeOut(animationSpec = tween(durationMillis = 200))

  val backEnter =
    slideInHorizontally(
      animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
      initialOffsetX = { fullWidth -> -fullWidth / 4 },
    ) + fadeIn(animationSpec = tween(durationMillis = 220))

  val backExit =
    slideOutHorizontally(
      animationSpec = tween(durationMillis = 300, easing = FastOutSlowInEasing),
      targetOffsetX = { fullWidth -> fullWidth },
    ) + fadeOut(animationSpec = tween(durationMillis = 220))

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    transitionSpec = { forwardEnter togetherWith forwardExit },
    popTransitionSpec = { backEnter togetherWith backExit },
    predictivePopTransitionSpec = { backEnter togetherWith backExit },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(
            onOpenDetail = { sourceId -> backStack.add(Detail(sourceId)) },
            onOpenSettings = { backStack.add(Settings) },
            onOpenChat = { backStack.add(Chat) },
            viewModel = mainViewModel,
          )
        }
        entry<Chat> {
          ChatScreen(
            onBack = { backStack.removeLastOrNull() },
            onOpenDetail = { sourceId -> backStack.add(Detail(sourceId)) },
            onOpenSettings = { backStack.add(Settings) },
          )
        }
        entry<Detail> { key ->
          DetailScreen(
            sourceId = key.sourceId,
            onBack = {
              mainViewModel.reloadCacheOnly()
              backStack.removeLastOrNull()
            },
          )
        }
        entry<Settings> {
          SettingsScreen(
            onBack = {
              mainViewModel.syncPrefsAndReload()
              backStack.removeLastOrNull()
            },
          )
        }
      },
  )
}
