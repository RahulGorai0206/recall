package com.rahulgorai.recall.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** A small matching set of rounded line icons, so the app doesn't need the huge icon library. */
object Icons {
  private fun line(name: String, vararg d: String, fill: Boolean = false) =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).apply {
      d.forEach {
        addPath(
          PathParser().parsePathString(it).toNodes(),
          fill = if (fill) SolidColor(Color.Black) else null,
          stroke = SolidColor(Color.Black), strokeLineWidth = 1.9f,
          strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round,
        )
      }
    }.build()

  val Library = line("library", "M4 5.5h6v13H4z", "M14 5.5h6v5h-6z", "M14 14.5h6v4h-6z")
  val Ask = line("ask", "M4 11.5a7.5 7 0 0 1 7.5 -7h1a7.5 7 0 0 1 0 14H5l1.2 -2.8A6.8 6.8 0 0 1 4 11.5z", "M9 11.5h.01", "M12 11.5h.01", "M15 11.5h.01")
  val Settings = line("settings", "M4 7h9", "M17 7h3", "M15 5v4", "M4 17h3", "M11 17h9", "M9 15v4")
  val Back = line("back", "M19 12H5", "M11 6l-6 6 6 6")
  val Send = line("send", "M12 19V5", "M6 11l6 -6 6 6")
  val Open = line("open", "M14 5h5v5", "M19 5l-8 8", "M17 14v3a2 2 0 0 1 -2 2H7a2 2 0 0 1 -2 -2V9a2 2 0 0 1 2 -2h3")
  val Copy = line("copy", "M9 9h10v10H9z", "M5 15V5h10")
  val Delete = line("delete", "M5 7h14", "M10 7V5h4v2", "M7 7l1 12h8l1 -12")
  val Retry = line("retry", "M19 12a7 7 0 1 1 -2.2 -5.1", "M19 4v4h-4")
  val Close = line("close", "M6 6l12 12", "M18 6L6 18")
  val Check = line("check", "M5 12.5l4.5 4.5L19 7.5")
  val Play = line("play", "M8 5.5v13l10.5 -6.5z", fill = true)
  val Plus = line("plus", "M12 5v14", "M5 12h14")
  val Share = line("share", "M12 15V4", "M8 8l4 -4 4 4", "M6 12v6a2 2 0 0 0 2 2h8a2 2 0 0 0 2 -2v-6")
  val Lines = line("lines", "M5 7h14", "M5 12h14", "M5 17h9")
  val Lock = line("lock", "M6 11h12v9H6z", "M9 11V8a3 3 0 0 1 6 0v3")
  val SignOut = line("sign out", "M15 12H4", "M8 8l-4 4 4 4", "M13 5h5a2 2 0 0 1 2 2v10a2 2 0 0 1 -2 2h-5")
}
