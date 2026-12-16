import QtQuick
import QtQuick.Shapes

// Suzu's mark: 鈴 (suzu, "bell"), drawn as a shape so it needs no installed
// font and takes any color. The outline is Noto Sans CJK JP Bold (SIL Open
// Font License), scaled into a 100x100 box.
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
    // The outline's strokes overlap (as in the font); even-odd would punch
    // holes where they cross.
    fillRule: ShapePath.WindingFill
    scale: Qt.size(root.size / 100, root.size / 100)
    PathSvg { path: "M54.51 32.63V42.98H84.53V32.63ZM46.11 50.15V60.5H87.6V50.15ZM58.2 54.05V98.1H70.08V54.05ZM69.16 14.09C74.49 23.21 84.02 35.3 93.03 42.26C94.98 38.58 97.64 34.17 100 31.2C90.57 25.15 80.74 12.96 74.39 1.9H63.22C58.61 11.73 48.87 25.15 38.93 32.43C41.19 35.09 44.06 39.6 45.39 42.88C55.23 35.3 64.14 23.31 69.16 14.09ZM82.48 50.15V75.67C82.48 76.79 82.07 77.1 80.84 77.1C79.61 77.1 75.41 77.1 71.62 77C73.05 80.07 74.49 84.78 74.8 88.17C81.35 88.17 85.96 87.96 89.45 86.22C93.03 84.38 93.85 81.2 93.85 75.97V50.15ZM9.12 27.41V37.65H41.09V27.41ZM4.71 45.13V55.58H43.24V45.13ZM5.53 61.53C7.27 67.16 8.81 74.54 9.12 79.46L17.62 77C17.01 72.28 15.37 65.01 13.52 59.48ZM3.18 84.99 5.64 95.95C16.8 94.01 31.86 91.44 45.9 88.78L45.18 78.43C29.92 80.99 13.73 83.56 3.18 84.99ZM34.53 58.56C33.81 63.68 32.07 71.06 30.64 75.87L38.01 78.02C39.75 73.62 41.7 66.85 43.75 60.81ZM19.06 31.71V88.68L29.71 86.73V31.71ZM19.06 1.9C15.57 9.99 9.22 19.62 0 26.9C2.46 28.64 5.94 32.63 7.58 35.19C18.24 25.97 24.9 15.42 29.2 7.53V4.25H25.61V1.9ZM20.59 1.9V10.6H22.64C28.38 15.32 35.35 23.92 38.63 29.15L46.62 19.83C42.93 14.5 35.25 7.12 29.1 1.9Z" }
  }
}
