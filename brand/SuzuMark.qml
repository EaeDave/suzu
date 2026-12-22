import QtQuick
import QtQuick.Shapes
import "BellShape.js" as BellShape

// Suzu's mark: a bell that is the month's page, its days cut out and its corner,
// fainter, showing the next one. No gap at the corner: a cut across a bell reads
// as "muted". Drawn as shapes (BellShape.js), so it takes any color.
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
    PathSvg { path: BellShape.hanging(root.size) + BellShape.clapper(root.size) }
  }

  ShapePath {
    fillColor: Qt.alpha(root.color, root.color.a / 2)
    strokeColor: "transparent"
    scale: Qt.size(root.size / 100, root.size / 100)
    PathSvg { path: BellShape.CORNER }
  }
}
