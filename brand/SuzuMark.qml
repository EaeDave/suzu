import QtQuick
import QtQuick.Shapes

// Suzu's mark: a bell that is the month's page, its days cut out and its corner,
// fainter, showing the next one. No gap at the corner: a cut across a bell reads
// as "muted". Drawn as shapes in a 100x100 box (assets/suzu-mark.svg, the same
// paths), so it takes any color. Small (the bar), the days would only blur: the
// bell is plain.
Shape {
  id: root

  property color color: "white"
  property real size: 32

  width: size
  height: size
  preferredRendererType: Shape.CurveRenderer

  ShapePath {
    fillColor: root.color
    strokeColor: "transparent"
    // The days run against the outline, so winding leaves them open.
    fillRule: ShapePath.WindingFill
    scale: Qt.size(root.size / 100, root.size / 100)
    PathSvg {
      path: root.size < 20
        ? "M41.93 8.07A8.07 8.07 0 1 0 58.07 8.07A8.07 8.07 0 1 0 41.93 8.07ZM47.46 8.07A2.54 2.54 0 1 1 52.54 8.07A2.54 2.54 0 1 1 47.46 8.07ZM50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L57.82 80.93L81.07 61.14C79.61 56.09 78.75 50.22 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49ZM41.98 92.67A8.02 8.02 0 1 0 58.02 92.67A8.02 8.02 0 1 0 41.98 92.67Z"
        : "M42.91 7.09A7.09 7.09 0 1 0 57.09 7.09A7.09 7.09 0 1 0 42.91 7.09ZM47.31 7.09A2.69 2.69 0 1 1 52.69 7.09A2.69 2.69 0 1 1 47.31 7.09ZM50 11.49C31.42 11.49 22.62 25.18 21.64 42.79C20.66 61.37 16.75 70.17 7.95 80.93L57.82 80.93L81.07 61.14C79.61 56.09 78.75 50.22 78.36 42.79C77.38 25.18 68.58 11.49 50 11.49ZM33.18 27.14A4.11 4.11 0 1 1 41.39 27.14A4.11 4.11 0 1 1 33.18 27.14ZM45.89 27.14A4.11 4.11 0 1 1 54.11 27.14A4.11 4.11 0 1 1 45.89 27.14ZM58.61 27.14A4.11 4.11 0 1 1 66.82 27.14A4.11 4.11 0 1 1 58.61 27.14ZM33.18 39.36A4.11 4.11 0 1 1 41.39 39.36A4.11 4.11 0 1 1 33.18 39.36ZM45.89 39.36A4.11 4.11 0 1 1 54.11 39.36A4.11 4.11 0 1 1 45.89 39.36ZM58.61 39.36A4.11 4.11 0 1 1 66.82 39.36A4.11 4.11 0 1 1 58.61 39.36ZM33.18 51.59A4.11 4.11 0 1 1 41.39 51.59A4.11 4.11 0 1 1 33.18 51.59ZM45.89 51.59A4.11 4.11 0 1 1 54.11 51.59A4.11 4.11 0 1 1 45.89 51.59ZM58.61 51.59A4.11 4.11 0 1 1 66.82 51.59A4.11 4.11 0 1 1 58.61 51.59ZM42.67 92.67A7.33 7.33 0 1 0 57.33 92.67A7.33 7.33 0 1 0 42.67 92.67Z"
    }
  }

  ShapePath {
    fillColor: Qt.alpha(root.color, root.color.a / 2)
    strokeColor: "transparent"
    scale: Qt.size(root.size / 100, root.size / 100)
    PathSvg { path: "M57.82 80.93L92.05 80.93C85.21 72.13 81.78 65.77 81.07 61.14Z" }
  }
}
