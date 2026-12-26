package sk.cmeliak.app.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Custom 24x24 Material-style departure board icon featuring a front-view train on rails
 * paired with a top-right clock dial (replacing the bus-based Material `DepartureBoard`).
 */
internal val TrainDepartureBoardIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "TrainDepartureBoard",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Train body + top roof cap with windshield and twin headlight cutouts
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.EvenOdd
        ) {
            // Outer rounded train silhouette (x = 1.5..12.5, y = 7.5..19.5) with roof cap (x = 5..9, y = 6.2..7.5)
            moveTo(4.0f, 7.5f)
            lineTo(5.0f, 7.5f)
            lineTo(5.0f, 6.6f)
            quadTo(5.0f, 6.2f, 5.4f, 6.2f)
            lineTo(8.6f, 6.2f)
            quadTo(9.0f, 6.2f, 9.0f, 6.6f)
            lineTo(9.0f, 7.5f)
            lineTo(10.0f, 7.5f)
            quadTo(12.5f, 7.5f, 12.5f, 10.0f)
            lineTo(12.5f, 18.0f)
            quadTo(12.5f, 19.5f, 11.0f, 19.5f)
            lineTo(3.0f, 19.5f)
            quadTo(1.5f, 19.5f, 1.5f, 18.0f)
            lineTo(1.5f, 10.0f)
            quadTo(1.5f, 7.5f, 4.0f, 7.5f)
            close()

            // Windshield cutout (x = 3.2..10.8, y = 10.2..13.8)
            moveTo(3.6f, 10.2f)
            lineTo(10.4f, 10.2f)
            quadTo(10.8f, 10.2f, 10.8f, 10.6f)
            lineTo(10.8f, 13.4f)
            quadTo(10.8f, 13.8f, 10.4f, 13.8f)
            lineTo(3.6f, 13.8f)
            quadTo(3.2f, 13.8f, 3.2f, 13.4f)
            lineTo(3.2f, 10.6f)
            quadTo(3.2f, 10.2f, 3.6f, 10.2f)
            close()

            // Left headlight cutout centered at (4.3, 16.7), r = 1.15
            moveTo(5.45f, 16.7f)
            arcTo(1.15f, 1.15f, 0f, isMoreThanHalf = true, isPositiveArc = true, 3.15f, 16.7f)
            arcTo(1.15f, 1.15f, 0f, isMoreThanHalf = true, isPositiveArc = true, 5.45f, 16.7f)
            close()

            // Right headlight cutout centered at (9.7, 16.7), r = 1.15
            moveTo(10.85f, 16.7f)
            arcTo(1.15f, 1.15f, 0f, isMoreThanHalf = true, isPositiveArc = true, 8.55f, 16.7f)
            arcTo(1.15f, 1.15f, 0f, isMoreThanHalf = true, isPositiveArc = true, 10.85f, 16.7f)
            close()
        }

        // Angled railway tracks and sleeper bar under the train
        path(fill = SolidColor(Color.Black)) {
            // Left rail
            moveTo(3.8f, 19.5f)
            lineTo(5.4f, 19.5f)
            lineTo(3.6f, 22.3f)
            lineTo(1.8f, 22.3f)
            close()

            // Right rail
            moveTo(8.6f, 19.5f)
            lineTo(10.2f, 19.5f)
            lineTo(12.2f, 22.3f)
            lineTo(10.4f, 22.3f)
            close()

            // Horizontal sleeper bar
            moveTo(3.2f, 20.6f)
            lineTo(10.8f, 20.6f)
            lineTo(10.8f, 21.5f)
            lineTo(3.2f, 21.5f)
            close()
        }

        // Top-right departure clock ring centered at (17.8, 6.2)
        path(
            fill = SolidColor(Color.Black),
            pathFillType = PathFillType.EvenOdd
        ) {
            // Outer circle r = 5.0
            moveTo(22.8f, 6.2f)
            arcTo(5.0f, 5.0f, 0f, isMoreThanHalf = true, isPositiveArc = true, 12.8f, 6.2f)
            arcTo(5.0f, 5.0f, 0f, isMoreThanHalf = true, isPositiveArc = true, 22.8f, 6.2f)
            close()

            // Inner cutout r = 3.4
            moveTo(21.2f, 6.2f)
            arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 14.4f, 6.2f)
            arcTo(3.4f, 3.4f, 0f, isMoreThanHalf = true, isPositiveArc = true, 21.2f, 6.2f)
            close()
        }

        // Clock hands
        path(fill = SolidColor(Color.Black)) {
            moveTo(17.1f, 3.6f)
            lineTo(18.4f, 3.6f)
            lineTo(18.4f, 5.9f)
            lineTo(20.3f, 7.1f)
            lineTo(19.6f, 8.2f)
            lineTo(17.1f, 6.6f)
            close()
        }
    }.build()
}
