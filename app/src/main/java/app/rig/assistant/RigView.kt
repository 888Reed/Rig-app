package app.rig.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.min
import kotlin.math.sin

/** Draws Rig on a 100x100 design grid scaled to the view. Animates only when not idle. */
class RigView(context: Context) : View(context) {

    enum class State { IDLE, LISTENING, LOOKING, THINKING }

    var state: State = State.IDLE
        set(value) {
            field = value
            invalidate()
        }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val t0 = SystemClock.uptimeMillis()

    private val steel = 0xFF444441.toInt()
    private val steelLight = 0xFF5F5E5A.toInt()
    private val metal = 0xFFB4B2A9.toInt()
    private val dark = 0xFF2C2C2A.toInt()
    private val black = 0xFF0B0B0B.toInt()
    private val orange = 0xFFD85A30.toInt()
    private val amber = 0xFFEF9F27.toInt()
    private val amberDark = 0xFF412402.toInt()

    private fun fill(color: Int) {
        p.style = Paint.Style.FILL
        p.color = color
    }

    private fun stroke(color: Int, w: Float) {
        p.style = Paint.Style.STROKE
        p.strokeWidth = w
        p.strokeCap = Paint.Cap.ROUND
        p.color = color
    }

    private fun poly(c: Canvas, vararg pts: Float) {
        path.reset()
        path.moveTo(pts[0], pts[1])
        var i = 2
        while (i < pts.size) {
            path.lineTo(pts[i], pts[i + 1])
            i += 2
        }
        path.close()
        c.drawPath(path, p)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val s = min(width, height) / 100f
        val t = (SystemClock.uptimeMillis() - t0) / 1000f
        c.save()
        c.scale(s, s)

        // treads
        fill(black)
        c.drawRoundRect(12f, 78f, 88f, 97f, 8f, 8f, p)
        fill(metal)
        c.drawCircle(24f, 87.5f, 5f, p)
        c.drawCircle(41f, 87.5f, 5f, p)
        c.drawCircle(59f, 87.5f, 5f, p)
        c.drawCircle(76f, 87.5f, 5f, p)

        // antenna and spindle
        stroke(metal, 2f)
        c.drawLine(60f, 24f, 63f, 11f, p)
        c.save()
        if (state == State.THINKING) c.rotate(t * 720f, 63f, 9f)
        fill(metal)
        poly(c, 63f, 3f, 68f, 9f, 63f, 15f, 58f, 9f)
        stroke(dark, 1.5f)
        c.drawLine(56f, 9f, 70f, 9f, p)
        c.restore()

        // shoulders
        fill(orange)
        poly(c, 12f, 44f, 22f, 41f, 22f, 60f, 12f, 57f)
        poly(c, 88f, 44f, 78f, 41f, 78f, 60f, 88f, 57f)

        // claws
        val snap = if (state == State.THINKING) sin(t * 10f) * 2f else 0f
        fill(metal)
        poly(c, 12f, 47f, 2f, 42f - snap, 5f, 50.5f)
        poly(c, 12f, 54f, 2f, 59f + snap, 5f, 50.5f)
        poly(c, 88f, 47f, 98f, 42f, 95f, 50.5f)
        poly(c, 88f, 54f, 98f, 59f, 95f, 50.5f)

        // body
        fill(steel)
        poly(c, 28f, 24f, 72f, 24f, 78f, 30f, 78f, 74f, 72f, 78f, 28f, 78f, 22f, 74f, 22f, 30f)
        fill(steelLight)
        poly(c, 22f, 30f, 28f, 24f, 44f, 24f, 22f, 46f)

        // visor
        fill(black)
        c.drawRect(27f, 39f, 73f, 53f, p)

        // lens
        var lx = 50f
        var lr = 5f
        when (state) {
            State.LOOKING -> lx += sin(t * 4f) * 13f
            State.THINKING -> lx += 10f
            State.LISTENING -> lr += sin(t * 6f) * 1.2f
            State.IDLE -> {}
        }
        fill(amber)
        c.drawCircle(lx, 46f, lr, p)
        fill(amberDark)
        c.drawCircle(lx, 46f, 2f, p)

        // brow (angled for the scowl)
        fill(steelLight)
        poly(c, 25f, 37f, 75f, 32f, 75f, 38f, 25f, 43f)

        // vent grille
        stroke(black, 1.6f)
        c.drawLine(40f, 58f, 60f, 58f, p)
        c.drawLine(40f, 62f, 60f, 62f, p)

        // hazard strip
        fill(orange)
        c.drawRect(26f, 68f, 74f, 75f, p)
        fill(dark)
        var x = 30f
        while (x < 70f) {
            poly(c, x, 68f, x + 5f, 68f, x + 1f, 75f, x - 4f, 75f)
            x += 11f
        }

        c.restore()
        if (state != State.IDLE) postInvalidateOnAnimation()
    }
}
