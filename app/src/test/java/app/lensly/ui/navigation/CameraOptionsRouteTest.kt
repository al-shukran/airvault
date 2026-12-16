package app.lensly.ui.navigation

import android.Manifest
import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.compose.navigation
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.lensly.ui.theme.CoverTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The accessible route into the hidden area (#4105): the camera's action Camera options, run through the app's own cover navigation. */
@RunWith(RobolectricTestRunner::class)
class CameraOptionsRouteTest {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun cameraOptionsOnTheCameraOpensTheHiddenArea() {
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
        lateinit var nav: NavHostController
        compose.setContent {
            CoverTheme {
                nav = rememberNavController()
                CoverNavHost(navController = nav) { _, _ -> hiddenStub() }
            }
        }

        val node = compose.onNodeWithContentDescription("Viewfinder").fetchSemanticsNode()
        val actions = node.config[SemanticsActions.CustomActions]
        assertEquals(listOf("Zoom in", "Zoom out", "Camera options"), actions.map { it.label })
        val action = actions.last()
        compose.runOnIdle { action.action() }
        compose.waitForIdle()

        assertEquals(LenslyRoute.HIDDEN, nav.currentDestination?.parent?.route)
        assertEquals(GateRoutes.GATE, nav.currentDestination?.route)
    }

    /** A hidden graph of the real shape: it starts on its gate, the only screen a move from outside may reach. */
    private fun NavGraphBuilder.hiddenStub() {
        navigation(startDestination = GateRoutes.GATE, route = LenslyRoute.HIDDEN) { composable(GateRoutes.GATE) {} }
    }
}
