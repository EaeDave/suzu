import QtQuick
import QtQuick.Shapes
import qs.Commons
import "BellShape.js" as BellShape
import "Swing.js" as Swing

// Suzu's mark as a real bell. It hangs by its ring, has weight and a clapper,
// and stays still until ring(). Each hit of the clapper sends out one echo, the
// bell's own outline. It also fills, from the rim up, to `level`. Still, it asks
// for no frames; with Omarchy's animations off it never swings.
Item {
  id: root

  property real size: 34
  property color color: "white"
  // How much of it is full, 0 to 1, in fillColor; at 1 its ring and clapper too.
  property real level: 0
  property color fillColor: color
  property color echoColor: color
  // How far an echo goes past the bell, in times its size.
  property real reach: 0.9
  // Seconds a 34 px bell takes to swing there and back.
  property real period: Swing.PERIOD
  // Behind the bell and its echoes, so they read over any wallpaper.
  property color halo: "transparent"
  // Where the bell and its clapper are in the swing, in degrees.
  property real angle: 0
  property real clapperAngle: 0
  readonly property bool swinging: frames.running
  // The clapper hit it this hard, 1 being a full one.
  signal hit(real force)

  readonly property real unit: size / 100
  readonly property var motion: Swing.still()
  readonly property real speed: Swing.speed(size, period)
  property int nextEcho: 0

  width: size
  height: size

  // As a push that would take it `degrees` out.
  function ring(degrees) {
    if (Style.duration(1) === 0) return
    Swing.strike(root.motion, degrees, root.speed)
    frames.start()
  }

  FrameAnimation {
    id: frames
    onTriggered: {
      // The animations were turned off with it swinging: it hangs straight.
      if (Style.duration(1) === 0) Object.assign(root.motion, Swing.still())
      var hits = Swing.move(root.motion, frameTime, root.speed)
      root.angle = root.motion.bell / Swing.RAD
      root.clapperAngle = root.motion.clapper / Swing.RAD
      for (var i = 0; i < hits.length; i++) {
        echoes.itemAt(root.nextEcho).send(hits[i])
        root.nextEcho = (root.nextEcho + 1) % echoes.count
        root.hit(hits[i])
      }
      if (!root.motion.moving) stop()
    }
  }

  // A push gives three hits hard enough to hear; one more for a second push.
  Repeater {
    id: echoes
    model: 4

    Shape {
      id: echo
      property real force: 0
      property real gone: 1
      readonly property real grown: 1.04 + root.reach * force * (1 - Math.pow(1 - gone, 2.4))
      readonly property real scaled: root.unit * grown

      function send(hit) {
        force = Math.min(hit, 1.3)
        travel.restart()
      }

      // Grows from the middle of the bell.
      x: 50 * (root.unit - scaled)
      y: 48 * (root.unit - scaled)
      visible: gone < 1
      opacity: Math.min(1, force) * 0.95 * Math.pow(1 - gone, 1.25)
      preferredRendererType: Shape.CurveRenderer

      NumberAnimation {
        id: travel
        target: echo
        property: "gone"
        from: 0
        to: 1
        duration: Style.duration(950 + 250 * Math.sqrt(root.size / 34))
      }

      ShapePath {
        strokeColor: Qt.alpha(root.halo, root.halo.a * 0.45)
        strokeWidth: root.halo.a > 0 ? 3.4 : -1
        fillColor: "transparent"
        joinStyle: ShapePath.RoundJoin
        scale: Qt.size(echo.scaled, echo.scaled)
        PathSvg { path: BellShape.OUTLINE }
      }
      ShapePath {
        strokeColor: root.echoColor
        strokeWidth: 1.35
        fillColor: "transparent"
        joinStyle: ShapePath.RoundJoin
        scale: Qt.size(echo.scaled, echo.scaled)
        PathSvg { path: BellShape.OUTLINE }
      }
    }
  }

  // A piece hung from the ring.
  component Part: Shape {
    property real turn: root.angle
    width: root.size
    height: root.size
    preferredRendererType: Shape.CurveRenderer
    transform: Rotation { origin.x: root.size / 2; origin.y: BellShape.HOOK * root.unit; angle: turn }
  }

  // The dark behind it, soft at the edge.
  Part {
    visible: root.halo.a > 0

    ShapePath {
      strokeColor: Qt.alpha(root.halo, root.halo.a * 0.28)
      strokeWidth: 13 * root.unit
      fillColor: "transparent"
      joinStyle: ShapePath.RoundJoin
      scale: Qt.size(root.unit, root.unit)
      PathSvg { path: BellShape.OUTLINE }
    }
    ShapePath {
      strokeColor: Qt.alpha(root.halo, root.halo.a * 0.4)
      strokeWidth: 6 * root.unit
      fillColor: root.halo
      joinStyle: ShapePath.RoundJoin
      scale: Qt.size(root.unit, root.unit)
      PathSvg { path: BellShape.OUTLINE }
    }
  }

  // The body fills as a gradient with a hard edge that moves: its colors stay
  // the same, so a level on its way makes no new gradient textures.
  property real crown: level >= 1 ? 1 : 0
  Behavior on crown { NumberAnimation { duration: Style.duration(140) } }
  readonly property real surface: (80.93 - 69.44 * Math.max(0, Math.min(1, level)) - 13 * crown) * unit

  component Metal: LinearGradient {
    property real strength: 1
    x1: 0
    x2: 0
    y1: root.surface - root.size
    y2: root.surface + root.size
    GradientStop { position: 0; color: Qt.alpha(root.color, root.color.a * strength) }
    GradientStop { position: 0.4995; color: Qt.alpha(root.color, root.color.a * strength) }
    GradientStop { position: 0.5005; color: Qt.alpha(root.fillColor, root.fillColor.a * strength) }
    GradientStop { position: 1; color: Qt.alpha(root.fillColor, root.fillColor.a * strength) }
  }

  Part {
    ShapePath {
      strokeColor: "transparent"
      // The days run against the outline, so winding leaves them open.
      fillRule: ShapePath.WindingFill
      fillGradient: Metal {}
      scale: Qt.size(root.unit, root.unit)
      PathSvg { path: BellShape.hanging(root.size) }
    }
    ShapePath {
      strokeColor: "transparent"
      fillGradient: Metal { strength: 0.5 }
      scale: Qt.size(root.unit, root.unit)
      PathSvg { path: BellShape.CORNER }
    }
  }

  Part {
    turn: root.clapperAngle

    ShapePath {
      strokeColor: Qt.alpha(root.halo, root.halo.a * 0.45)
      strokeWidth: root.halo.a > 0 ? 5 * root.unit : -1
      fillColor: Util.mix(root.color, root.fillColor, root.crown)
      scale: Qt.size(root.unit, root.unit)
      PathSvg { path: BellShape.clapper(root.size) }
    }
  }
}
