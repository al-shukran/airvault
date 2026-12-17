package app.lensly.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A write that fails after its screen has left does not navigate from that screen (#4236). */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h640dp-port-mdpi")
class LeftScreenNavigationTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private lateinit var nav: NavHostController

    /** Shows the screen "second" over "first", as a user does after leaving the first one. */
    private fun showTwoScreens() {
        compose.setContent {
            nav = rememberNavController()
            NavHost(navController = nav, startDestination = "first") {
                composable("first") {}
                composable("second") {}
                composable("apps/{walletId}") {}
            }
        }
        compose.waitForIdle()
        compose.runOnIdle { nav.navigate("second") }
        compose.waitForIdle()
    }

    @Test
    fun setUpAgainPopsWhileItsScreenIsOpen() {
        showTwoScreens()
        compose.runOnIdle { runBlocking { popAfterSetUpAgain(nav) } }
        compose.runOnIdle { assertEquals("first", nav.currentDestination?.route) }
    }

    @Test
    fun setUpAgainDoesNotPopOnceItsScreenHasLeft() {
        showTwoScreens()
        compose.runOnIdle {
            assertFailsWith<CancellationException> {
                runBlocking {
                    currentCoroutineContext().job.cancel()
                    popAfterSetUpAgain(nav)
                }
            }
            assertEquals("second", nav.currentDestination?.route)
        }
    }

    @Test
    fun addAccountShowsAppsWhileItsScreenIsOpen() {
        showTwoScreens()
        compose.runOnIdle { runBlocking { showAppsAfterUninstall(nav, "wallet") } }
        compose.runOnIdle { assertEquals("apps/{walletId}", nav.currentDestination?.route) }
    }

    @Test
    fun addAccountOpensNothingOnceItsScreenHasLeft() {
        showTwoScreens()
        compose.runOnIdle {
            assertFailsWith<CancellationException> {
                runBlocking {
                    currentCoroutineContext().job.cancel()
                    showAppsAfterUninstall(nav, "wallet")
                }
            }
            assertEquals("second", nav.currentDestination?.route)
        }
    }
}
