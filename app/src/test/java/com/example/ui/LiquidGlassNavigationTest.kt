package com.example.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.ui.components.glass.LiquidDroidNavigationBar
import com.example.ui.components.glass.LiquidGlassNavItem
import com.example.ui.components.glass.rememberLiquidDroidScrollState
import com.example.ui.screens.MainAppShell
import com.example.ui.theme.GVJVaultTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiquidGlassNavigationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var app: Application
    private lateinit var viewModel: MainViewModel

    @Before
    fun setup() {
        app = ApplicationProvider.getApplicationContext()
        viewModel = MainViewModel(app)
    }

    @Test
    fun testClickingHomeWhenHomeIsSelectedTriggersReselected() {
        var selectedId by mutableStateOf("home")
        var selectedItem: LiquidGlassNavItem? = null
        var reselectedItem: LiquidGlassNavItem? = null

        composeTestRule.setContent {
            GVJVaultTheme {
                LiquidDroidNavigationBar(
                    selectedId = selectedId,
                    scrollState = rememberLiquidDroidScrollState(),
                    onItemSelected = { item ->
                        selectedItem = item
                        selectedId = item.id
                    },
                    onItemReselected = { item ->
                        reselectedItem = item
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("liquid_nav_tab_home").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertTrue("reselectedItem should be home when home is clicked while active", reselectedItem?.id == "home")
        assertEquals(null, selectedItem)
    }

    @Test
    fun testClickingHomeWhenActorsIsSelectedTriggersSelected() {
        var selectedId by mutableStateOf("actor_studio")
        var selectedItem: LiquidGlassNavItem? = null
        var reselectedItem: LiquidGlassNavItem? = null

        composeTestRule.setContent {
            GVJVaultTheme {
                LiquidDroidNavigationBar(
                    selectedId = selectedId,
                    scrollState = rememberLiquidDroidScrollState(),
                    onItemSelected = { item ->
                        selectedItem = item
                        selectedId = item.id
                    },
                    onItemReselected = { item ->
                        reselectedItem = item
                    }
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("liquid_nav_tab_home").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()

        assertEquals("home", selectedItem?.id)
        assertEquals(null, reselectedItem)
    }

    @Test
    fun testTouchInputOnHomeItemInMainAppShell() {
        composeTestRule.setContent {
            GVJVaultTheme {
                MainAppShell(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()

        assertEquals(ScreenState.Home, viewModel.screenState.value)

        composeTestRule.onNodeWithTag("liquid_nav_tab_actor_studio").assertIsDisplayed().performTouchInput { click() }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.ActorStudio, viewModel.screenState.value)
        assertEquals(ActorStudioTab.ACTORS, viewModel.actorStudioActiveTab.value)

        composeTestRule.onNodeWithTag("liquid_nav_tab_home").assertIsDisplayed().performTouchInput { click() }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Home, viewModel.screenState.value)

        composeTestRule.onNodeWithTag("liquid_nav_tab_home").assertIsDisplayed().performTouchInput { click() }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Home, viewModel.screenState.value)
    }

    @Test
    @Config(sdk = [29])
    fun testLegacyApiFallbackRendersAndNavigatesCleanly() {
        composeTestRule.setContent {
            GVJVaultTheme {
                MainAppShell(viewModel = viewModel)
            }
        }
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Home, viewModel.screenState.value)

        composeTestRule.onNodeWithTag("liquid_nav_tab_onlyhaven").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        assertEquals(ScreenState.Onlyhaven, viewModel.screenState.value)
    }
}
