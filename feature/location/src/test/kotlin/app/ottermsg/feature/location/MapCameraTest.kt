package app.ottermsg.feature.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How the map's camera follows the screen (MapView's MapHolder.apply). */
class MapCameraTest {
    private val world = GeoPoint(20.0, 0.0)
    private val here = GeoPoint(48.8584, 2.2945) // a public landmark

    @Test fun firstFixAfterTheWorldViewAlsoZoomsIn() {
        // the picker and the live map start on the world at zoom 1 and get a position a moment later
        assertEquals(CameraMove(here, 15.0), cameraMove(world, 1.0, MapSpec(here, 15.0)))
    }

    @Test fun aNewPlaceKeepsTheUsersZoom() {
        assertEquals(CameraMove(GeoPoint(48.86, 2.2946), null), cameraMove(here, 14.0, MapSpec(GeoPoint(48.86, 2.2946), 14.0)))
    }

    @Test fun nothingNewLeavesTheCameraWhereTheUserPutIt() {
        assertNull(cameraMove(here, 14.0, MapSpec(here, 14.0, listOf(MapMarker(here, "x", "#000000")))))
    }
}
