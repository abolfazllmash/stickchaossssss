package com.stickchaos

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.*
import kotlin.random.Random

/**
 * Stick Chaos — single-file Android Canvas port.
 *
 * Input model (per the user's request):
 *   • Tap (top half) = JUMP
 *   • Hold (bottom half) = DUCK
 *   • NO slash button. When the stickman is holding the Mongol saber,
 *     it AUTO-SLICES any obstacle that enters the reach zone in front of him,
 *     building rapid-fire combos with juicy banners.
 */
class GameView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    // ---------- logical resolution (drawn here, scaled by matrix to view size) ----------
    private val W = 980f
    private val H = 360f
    private val GROUND_Y = 286f
    private val LINE_GAP = 34f

    // colors (paper + ink palette)
    private val cPaper = Color.parseColor("#F4EFE1")
    private val cInk = Color.parseColor("#1C1A14")
    private val cRule = Color.parseColor("#A9C3DC")
    private val cMargin = Color.parseColor("#D8584C")
    private val cHilite = Color.parseColor("#F2C14E")
    private val cPencil = Color.parseColor("#8E887A")

    // ---------- state machine ----------
    private enum class State { MENU, PLAY, DYING, DEAD }
    private var state = State.MENU

    // ---------- victory celebration states ----------
    private var isCelebrating = false
    private var celebrationTimer = 0f
    private var celebrationScore = 0
    private var lastCelebratedMilestone = 0
    private var shakePhase = 0f
    private var toxicMessage = ""
    private val toxicCelebrations = listOf(
        "OMG! %d points?! Shake that booty!",
        "You actually hit %d?! Lucky stars!",
        "Unbelievable, %d points! Show off!",
        "A %d-point legend. Shake those cheeks!",
        "%d points! Bow down to the doodle king!",
        "Insane! %d points of absolute chaos!"
    )

    // ---------- player ----------
    private data class Player(
        var x: Float = 120f, var y: Float = 286f, var vy: Float = 0f,
        val w: Float = 30f, val h: Float = 54f,
        var onGround: Boolean = true, var ducking: Boolean = false,
        var runPhase: Float = 0f, var visible: Boolean = true
    )
    private val player = Player()
    private val GRAV = 2400f
    private val JUMP_V = -760f

    private var speed = 360f
    private val SPEED_MAX = 880f
    private var distance = 0f
    
    private val prefs = context.getSharedPreferences("stick_chaos_prefs", Context.MODE_PRIVATE)
    private var best = prefs.getInt("high_score", 0)

    private var corruption = 0f
    private var glitchTriggeredAtMax = false
    private var shake = 0f
    private var glitchFlash = 0f
    private var redAtmosphereTransition = 0f

    // ---------- saber (auto-slash) ----------
    private var swordCharges = 0
    private var slashTimer = 0f
    private var slashCooldown = 0f
    private var hitstop = 0f
    private var kick = 0f
    private var armAura = 0f                  // pulsing aura when armed
    private var vestCharges = 0
    private var ghostTimer = 0f
    private var rageBannerShown = false

    // ---------- entities ----------
    private data class Obstacle(
        var x: Float, var y: Float, val w: Float, val h: Float,
        val kind: String, val fly: Boolean
    ) { val rect: RectF get() = RectF(x, y, x + w, y + h) }

    private data class Pickup(var x: Float, var y: Float, val kind: String, var bob: Float = 0f)
    private data class Cloud(var x: Float, var y: Float, val s: Float, val t: Int)
    private data class Debris(
        var x: Float, var y: Float, val w: Float, val h: Float,
        var vx: Float, var vy: Float, var rot: Float, val vr: Float,
        var life: Float, val max: Float, val col: Int
    )
    private data class Ink(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        val r: Float, var life: Float, val max: Float, val col: Int
    )
    private data class RagdollPart(
        var x: Float, var y: Float, var vx: Float, var vy: Float,
        var rot: Float, val vr: Float, val kind: String, val len: Float, var life: Float
    )
    private data class Meteor(
        var x: Float, var y: Float,
        var vx: Float, var vy: Float,
        var length: Float, var color: Int,
        var life: Float, val maxLife: Float
    )

    private val obstacles = ArrayList<Obstacle>()
    private val clouds = ArrayList<Cloud>()
    private val pickups = ArrayList<Pickup>()
    private val debris = ArrayList<Debris>()
    private val ink = ArrayList<Ink>()
    private val ragdoll = ArrayList<RagdollPart>()
    private val meteors = ArrayList<Meteor>()

    private var spawnTimer = 0f
    private var nextGap = 1.1f
    private var swordSpawnTimer = 0f

    // ---------- combo system ----------
    private data class ComboTier(val n: Int, val label: String, val color: Int, val mult: Float, val bonus: Int)
    private val comboTiers = listOf(
        ComboTier(2,  "DOUBLE SLICE", cInk,    1.5f, 140),
        ComboTier(3,  "TRIPLE!",      cMargin, 2.0f, 260),
        ComboTier(5,  "SLAUGHTER!",   cMargin, 3.0f, 520),
        ComboTier(7,  "BLOODBATH!!",  cMargin, 4.0f, 800),
        ComboTier(10, "GODLIKE!!!",   cMargin, 5.0f, 1300),
        ComboTier(15, "MONGOL FURY",  cMargin, 7.0f, 2100),
        ComboTier(20, "REALITY ENDED",cMargin, 10f,  3600)
    )
    private var combo = 0
    private var comboTimer = 0f
    private val COMBO_WINDOW = 1.9f
    private var bannerText = ""
    private var bannerColor = cInk
    private var bannerTimer = 0f
    private val bannerMax = 1.2f

    // ---------- death cinematic ----------
    private var dyingTimer = 0f
    private var slowmo = 1f
    private var scribbleOut = 0f
    private var deathMsg = ""

    private val deaths = listOf(
        "You were defeated by accounting.",
        "You became too logical.",
        "The chicken won.",
        "404: skill not found.",
        "A traffic cone out-stickmanned you.",
        "Reality corrected itself. You were the bug.",
        "Tripped over your own doodle.",
        "Physics filed a complaint.",
        "Outsmarted by a paper airplane.",
        "The notebook closed on you.",
        "Erased by the eraser.",
        "Gravity took a personal day.",
        "Defeated. By a Tuesday.",
        "The cone was sentient. You were not."
    )

    // ---------- paints ----------
    private val paintInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cInk; style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val paintFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cInk; style = Paint.Style.FILL }
    private val paintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = cInk; typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD); isFakeBoldText = true
    }
    private val paintBg = Paint().apply { color = cPaper; style = Paint.Style.FILL }

    // matrix to scale logical -> view
    private val mat = Matrix()
    private var lastFrameNs = 0L

    init {
        isFocusable = true
        reset()
    }

    // ===================== input =====================
    private var duckPointerId = -1
    
    fun handleBackPressed(): Boolean {
        if (state == State.PLAY || state == State.DEAD || state == State.DYING) {
            state = State.MENU
            reset()
            return true
        }
        return false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val idx = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val tx = event.getX(idx)
                val ty = event.getY(idx)
                
                // Convert to logical coords
                val lx = tx * (W / width)
                val ly = ty * (H / height)
                
                // Pause button hitbox check in PLAY mode
                if (state == State.PLAY && lx >= 550f - 35f && lx <= 550f + 35f && ly >= 35f - 35f && ly <= 35f + 35f) {
                    bannerText = "THIS GAME HAS NO PAUSE! 😈"
                    bannerColor = cMargin
                    bannerTimer = bannerMax * 1.5f
                    spawnInkBurst(550f, 35f, 15, cMargin)
                    shake = 0.5f
                    return true
                }

                if (state == State.MENU || state == State.DEAD) { startGame(); return true }
                if (state == State.DYING) return true
                if (ty > height * 0.55f) {
                    duckPointerId = event.getPointerId(idx)
                    player.ducking = true
                } else {
                    jump()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.getPointerId(idx) == duckPointerId) {
                    duckPointerId = -1; player.ducking = false
                }
            }
        }
        return true
    }

    private fun jump() {
        if (state != State.PLAY) return
        if (player.onGround) { player.vy = JUMP_V; player.onGround = false }
    }

    // ===================== lifecycle =====================
    private fun reset() {
        obstacles.clear(); clouds.clear(); pickups.clear(); meteors.clear()
        debris.clear(); ink.clear(); ragdoll.clear()
        distance = 0f; speed = 360f; corruption = 0f; glitchTriggeredAtMax = false; shake = 0f; glitchFlash = 0f; redAtmosphereTransition = 0f
        spawnTimer = 0f; nextGap = 1.1f; swordSpawnTimer = 0f
        swordCharges = 0; slashTimer = 0f; slashCooldown = 0f; hitstop = 0f; kick = 0f; armAura = 0f
        vestCharges = 0; ghostTimer = 0f; rageBannerShown = false
        combo = 0; comboTimer = 0f; bannerText = ""; bannerTimer = 0f
        dyingTimer = 0f; slowmo = 1f; scribbleOut = 0f
        isCelebrating = false
        celebrationTimer = 0f
        celebrationScore = 0
        lastCelebratedMilestone = 0
        shakePhase = 0f
        toxicMessage = ""
        player.y = GROUND_Y; player.vy = 0f; player.onGround = true; player.ducking = false
        player.visible = true
        repeat(3) { spawnCloud() }
    }

    private fun startGame() { reset(); state = State.PLAY }

    private fun killPlayer(at: PointF?) {
        if (state != State.PLAY) return
        state = State.DYING
        player.visible = false
        dyingTimer = 0f; slowmo = 0.18f; scribbleOut = 0f
        hitstop = 0.12f; kick = 18f; glitchFlash = 0.35f
        val px = at?.x ?: player.x
        val py = at?.y ?: (player.y - player.h / 2)
        ragdoll.add(RagdollPart(player.x, player.y - player.h + 2, -40f - Random.nextFloat()*60f, -360f - Random.nextFloat()*120f, 0f, -6f + Random.nextFloat()*12f, "head", 9f, 1.5f))
        ragdoll.add(RagdollPart(player.x, player.y - 30,  30f + Random.nextFloat()*60f, -260f - Random.nextFloat()*120f, 0.2f, 5f, "torso", 24f, 1.5f))
        ragdoll.add(RagdollPart(player.x, player.y - 22, -180f - Random.nextFloat()*80f, -220f - Random.nextFloat()*100f, -0.6f, -8f, "limb", 20f, 1.5f))
        ragdoll.add(RagdollPart(player.x, player.y - 22,  180f + Random.nextFloat()*80f, -200f - Random.nextFloat()*100f,  0.6f,  9f, "limb", 20f, 1.5f))
        ragdoll.add(RagdollPart(player.x, player.y - 8,  -120f - Random.nextFloat()*70f, -300f - Random.nextFloat()*100f, -0.3f, -7f, "limb", 22f, 1.5f))
        ragdoll.add(RagdollPart(player.x, player.y - 8,   140f + Random.nextFloat()*70f, -280f - Random.nextFloat()*100f,  0.3f,  8f, "limb", 22f, 1.5f))
        spawnInkBurst(px, py, 36, cMargin)
        if (bannerTimer > 0f) bannerTimer = min(bannerTimer, 0.4f)
        postDelayed({ if (state == State.DYING) finishDeath() }, 1400)
    }

    private fun finishDeath() {
        state = State.DEAD
        val currentScore = (distance / 10f).toInt()
        if (currentScore > best) {
            best = currentScore
            prefs.edit().putInt("high_score", best).apply()
        }
        deathMsg = deaths[Random.nextInt(deaths.size)]
    }

    // ===================== spawning =====================
    private fun spawnObstacle() {
        val r = Random.nextFloat()
        val kind: String; val w: Float; val h: Float; val fly: Boolean
        when {
            r < 0.26f -> { kind = "spike";   w = 26f; h = 30f; fly = false }
            r < 0.52f -> { kind = "cone";    w = 30f; h = 38f; fly = false }
            r < 0.72f -> { kind = "chicken"; w = 34f; h = 30f; fly = false }
            r < 0.86f -> { kind = "worker";  w = 26f; h = 50f; fly = false }
            else      -> { kind = "plane";   w = 44f; h = 24f; fly = true  }
        }
        val y = if (fly) GROUND_Y - 64f else GROUND_Y - h
        obstacles.add(Obstacle(W + 30f, y, w, h, kind, fly))
    }

    private fun spawnCloud() {
        clouds.add(Cloud(W + 40f, 40f + Random.nextFloat()*90f, 0.25f + Random.nextFloat()*0.25f, Random.nextInt(3)))
    }

    private fun spawnPickup() {
        val r = Random.nextFloat()
        val kind = when {
            r < 0.45f -> "sword"
            r < 0.75f -> "vest"
            else -> "ghost"
        }
        // Reduce vest and ghost frequency by 50% as requested, while keeping sword untouched
        if ((kind == "vest" || kind == "ghost") && Random.nextFloat() < 0.5f) {
            return
        }
        val py = GROUND_Y - (50f + Random.nextFloat() * 70f)
        pickups.add(Pickup(W + 30f, py, kind, Random.nextFloat() * 6.28f))
    }

    private fun spawnInkBurst(x: Float, y: Float, n: Int, col: Int) {
        repeat(n) {
            val a = Random.nextFloat()*6.28f
            val sp = 60f + Random.nextFloat()*220f
            ink.add(Ink(x, y, cos(a)*sp + 70f, sin(a)*sp - 50f, 1.5f + Random.nextFloat()*3.5f, 0.7f, 0.7f, col))
        }
    }

    private fun sliceObstacle(o: Obstacle) {
        obstacles.remove(o)
        val cx = o.x + o.w/2; val cy = o.y + o.h/2
        val col = if (o.kind == "spike") cMargin else cInk
        debris.add(Debris(o.x, o.y, o.w, o.h*0.55f, 80f+Random.nextFloat()*70f, -260f-Random.nextFloat()*120f, 0f, -7f, 0.95f, 0.95f, col))
        debris.add(Debris(o.x, cy,  o.w, o.h*0.55f, 55f+Random.nextFloat()*70f,  -70f-Random.nextFloat()*90f,  0f,  6f, 0.95f, 0.95f, col))
        spawnInkBurst(cx, cy, 14, cMargin)
    }

    // ===================== combo =====================
    private fun showBanner(text: String, color: Int) {
        bannerText = text; bannerColor = color; bannerTimer = bannerMax
    }
    private fun registerComboHit() {
        combo++
        comboTimer = COMBO_WINDOW
        val tier = comboTiers.firstOrNull { it.n == combo }
        if (tier != null) {
            distance += tier.bonus
            kick = max(kick, 12f)
            hitstop = max(hitstop, 0.08f)
            showBanner(tier.label, tier.color)
            // gentle slow-mo on big tiers
            if (tier.n >= 5) { slowmo = 0.55f }
        }
    }

    // ===================== auto-slash =====================
    private fun updateAutoSlash(dt: Float) {
        if (swordCharges <= 0) return
        if (slashCooldown > 0f) { slashCooldown -= dt; return }
        // reach zone in front of stickman (covers ground + low air, so paper plane also hits)
        val reach = RectF(player.x + 4f, GROUND_Y - 110f, player.x + 112f, GROUND_Y + 6f)
        val toSlice = obstacles.filter { RectF.intersects(reach, it.rect) }
        if (toSlice.isEmpty()) return
        for (o in toSlice) {
            if (swordCharges <= 0) break
            sliceObstacle(o)
            swordCharges--
            registerComboHit()
        }
        slashTimer = 0.22f
        slashCooldown = 0.14f          // rhythmic but fast = chains feel insane
        hitstop = max(hitstop, 0.06f)
        kick = max(kick, 10f)
        // base score per hit, scaled by current combo tier
        var mult = 1f
        for (t in comboTiers) if (combo >= t.n) mult = t.mult
        distance += 220f * mult * toSlice.size
    }

    private fun getHighestMilestonePassed(score: Int): Int {
        if (score >= 10000) {
            return (score / 10000) * 10000
        }
        if (score >= 5000) return 5000
        if (score >= 1000) return 1000
        return 0
    }

    private fun spawnMeteor() {
        // Can spawn from the top, sliding down-left
        val startX = Random.nextFloat() * (W + 200f)
        val startY = -40f
        val angleRad = (120f + Random.nextFloat() * 25f) * PI.toFloat() / 180f
        val speedVal = 650f + Random.nextFloat() * 450f
        val vx = cos(angleRad) * speedVal
        val vy = sin(angleRad) * speedVal
        val length = 35f + Random.nextFloat() * 55f
        val color = when (Random.nextInt(4)) {
            0 -> cMargin
            1 -> cHilite
            2 -> Color.parseColor("#4B9CD3")
            else -> cInk
        }
        val maxLife = 1.0f + Random.nextFloat() * 1.5f
        meteors.add(Meteor(startX, startY, vx, vy, length, color, maxLife, maxLife))
    }

    private fun updateMeteors(dt: Float) {
        val iterator = meteors.iterator()
        while (iterator.hasNext()) {
            val m = iterator.next()
            m.x += m.vx * dt
            m.y += m.vy * dt
            m.life -= dt
            if (m.life <= 0f || m.y > GROUND_Y || m.x < -100f) {
                iterator.remove()
            }
        }
    }

    private fun drawMeteors(c: Canvas) {
        paintInk.style = Paint.Style.STROKE
        for (m in meteors) {
            val ratio = (m.life / m.maxLife).coerceIn(0f, 1f)
            paintInk.color = m.color
            paintInk.strokeWidth = 3.5f * ratio + 1f
            paintInk.alpha = (ratio * 255).toInt().coerceIn(0, 255)
            
            val speedMag = sqrt(m.vx * m.vx + m.vy * m.vy)
            if (speedMag > 0f) {
                val dx = -(m.vx / speedMag) * m.length
                val dy = -(m.vy / speedMag) * m.length
                c.drawLine(m.x, m.y, m.x + dx, m.y + dy, paintInk)
                
                // Tip highlight or splash
                paintFill.color = m.color
                paintFill.alpha = (ratio * 255).toInt().coerceIn(0, 255)
                c.drawCircle(m.x, m.y, 2f + 1.5f * ratio, paintFill)
            }
        }
        paintInk.alpha = 255
        paintInk.strokeWidth = 2f
        paintFill.alpha = 255
    }

    private fun interpolateColor(colorStart: Int, colorEnd: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        val r = (Color.red(colorStart) + (Color.red(colorEnd) - Color.red(colorStart)) * f).toInt()
        val g = (Color.green(colorStart) + (Color.green(colorEnd) - Color.green(colorStart)) * f).toInt()
        val b = (Color.blue(colorStart) + (Color.blue(colorEnd) - Color.blue(colorStart)) * f).toInt()
        val a = (Color.alpha(colorStart) + (Color.alpha(colorEnd) - Color.alpha(colorStart)) * f).toInt()
        return Color.argb(a, r, g, b)
    }

    private fun getCurrentPaperColor(): Int {
        val targetRedPaper = Color.parseColor("#9B1A12")
        return interpolateColor(cPaper, targetRedPaper, redAtmosphereTransition)
    }

    private fun getCurrentRuleColor(): Int {
        val targetRedRule = Color.parseColor("#4A0D09")
        return interpolateColor(cRule, targetRedRule, redAtmosphereTransition)
    }

    private fun getCurrentBloodColor(): Int {
        return interpolateColor(cMargin, cInk, redAtmosphereTransition)
    }

    // ===================== update =====================
    private fun update(rawDt: Float) {
        // bound dt
        val dt = min(rawDt, 0.05f)

        val score = (distance / 10f).toInt()
        val targetRed = if (score >= 10000) 1f else 0f
        if (redAtmosphereTransition < targetRed) {
            redAtmosphereTransition = min(targetRed, redAtmosphereTransition + dt * 0.75f)
        } else if (redAtmosphereTransition > targetRed) {
            redAtmosphereTransition = max(targetRed, redAtmosphereTransition - dt * 2.0f)
        }

        // dying cinematic
        if (state == State.DYING) {
            dyingTimer += dt
            slowmo = min(1f, 0.18f + dyingTimer * 0.9f)
            val sdt = dt * slowmo
            obstacles.forEach { it.x -= speed * sdt * 0.5f }
            pickups.forEach { it.x -= speed * sdt * 0.5f; it.bob += sdt * 4f }
            clouds.forEach { it.x -= speed * it.s * sdt * 0.5f }
            updateEffects(sdt)
            if (dyingTimer > 0.9f) scribbleOut = min(1f, (dyingTimer - 0.9f) / 0.5f)
            return
        }
        if (state != State.PLAY) { updateEffects(dt); return }
        if (isCelebrating) {
            celebrationTimer -= dt
            shakePhase += dt
            if (celebrationTimer <= 0f) {
                isCelebrating = false
                spawnTimer = 0f
                nextGap = 1.3f // Give the player a fair head-start when resuming!
            }
            updateEffects(dt)
            return
        }
        if (hitstop > 0f) { hitstop -= dt; return }

        // slowmo ease back to normal during play
        if (slowmo < 1f) slowmo = min(1f, slowmo + dt * 1.2f)
        val gdt = dt * slowmo

        distance += speed * gdt
        
        val currentScore = (distance / 10f).toInt()
        val milestone = getHighestMilestonePassed(currentScore)
        if (milestone > lastCelebratedMilestone) {
            lastCelebratedMilestone = milestone
            isCelebrating = true
            celebrationTimer = 4.2f
            celebrationScore = milestone
            shakePhase = 0f
            toxicMessage = toxicCelebrations[Random.nextInt(toxicCelebrations.size)].format(milestone)
            obstacles.clear() // Clear obstacles for clean transition
            spawnInkBurst(player.x, player.y - player.h, 24, cHilite)
            spawnInkBurst(player.x + 30f, player.y - player.h + 10f, 16, cMargin)
        }

        speed = min(SPEED_MAX, 360f + distance * 0.012f)
        if (currentScore >= 30000) {
            speed *= 2f
            if (!rageBannerShown) {
                rageBannerShown = true
                bannerText = "🔥 RAGE MODE: DOUBLE SPEED! 🔥"
                bannerColor = cMargin
                bannerTimer = bannerMax * 1.5f
                spawnInkBurst(player.x, player.y - player.h, 25, cMargin)
            }
            if (Random.nextFloat() < 0.18f) {
                spawnMeteor()
            }
        }
        corruption = min(100f, distance / 90f)
        if (corruption >= 100f && !glitchTriggeredAtMax) {
            glitchTriggeredAtMax = true
            glitchFlash = 0.5f
        }
        if (glitchFlash > 0f) glitchFlash -= dt
        shake = if (corruption > 60f) (corruption - 60f) / 40f else 0f

        if (ghostTimer > 0f) {
            ghostTimer = max(0f, ghostTimer - gdt)
        }

        // player physics
        player.vy += GRAV * gdt
        player.y += player.vy * gdt
        if (player.y >= GROUND_Y) { player.y = GROUND_Y; player.vy = 0f; player.onGround = true }
        if (player.onGround) player.runPhase += gdt * speed * 0.03f

        // spawn obstacles
        spawnTimer += gdt
        val gapScale = max(0.55f, 1f - distance * 0.000018f)
        if (spawnTimer > nextGap * gapScale) {
            spawnObstacle()
            spawnTimer = 0f
            nextGap = 0.85f + Random.nextFloat() * 0.9f
        }
        obstacles.forEach { it.x -= speed * gdt }
        obstacles.removeAll { it.x + it.w < -20f }

        // clouds
        if (Random.nextFloat() < 0.01f) spawnCloud()
        clouds.forEach { it.x -= speed * it.s * gdt }
        clouds.removeAll { it.x < -80f }

        // pickups spawning & tracking
        swordSpawnTimer += gdt
        if (swordSpawnTimer > 6f + Random.nextFloat()*5f) { spawnPickup(); swordSpawnTimer = 0f }
        pickups.forEach { it.x -= speed * gdt; it.bob += gdt * 4f }
        val pickedUp = pickups.filter { p ->
            val sy = p.y + sin(p.bob) * 6f
            val pickBox = RectF(p.x - 15f, sy - 15f, p.x + 15f, sy + 15f)
            val playerBox = RectF(player.x - 15f, player.y - player.h, player.x + 15f, player.y)
            RectF.intersects(pickBox, playerBox)
        }
        for (p in pickedUp) {
            when (p.kind) {
                "sword" -> {
                    swordCharges = min(9, swordCharges + 3)
                    spawnInkBurst(p.x, p.y + sin(p.bob)*6f, 7, cHilite)
                    bannerText = "✨ SABER ARMED ✨"
                    bannerColor = cHilite
                    bannerTimer = bannerMax
                }
                "vest" -> {
                    vestCharges = 2
                    spawnInkBurst(p.x, p.y + sin(p.bob)*6f, 10, Color.parseColor("#7FB069"))
                    bannerText = "🛡️ BULLETPROOF VEST! 🛡️"
                    bannerColor = Color.parseColor("#7FB069")
                    bannerTimer = bannerMax
                }
                "ghost" -> {
                    ghostTimer = 10f
                    spawnInkBurst(p.x, p.y + sin(p.bob)*6f, 12, Color.parseColor("#4B9CD3"))
                    bannerText = "👻 GHOST MODE ON! 👻"
                    bannerColor = Color.parseColor("#4B9CD3")
                    bannerTimer = bannerMax
                }
            }
            distance += 120f
        }
        pickups.removeAll(pickedUp)
        pickups.removeAll { it.x < -40f }

        armAura = (armAura + gdt * 3f) % 6.28f

        // AUTO-SLASH (no button — the saber decides)
        updateAutoSlash(gdt)

        updateEffects(gdt)

        // collision (forgiving hitbox — Dino-style fairness).
        // If the saber sliced something this frame, that obstacle is already gone, so no death.
        if (ghostTimer <= 0f) {
            val pad = 6f
            val ph = if (player.ducking) 30f else player.h
            val py = if (player.ducking) player.y - 30f else player.y - player.h
            val pb = RectF(player.x - player.w/2 + pad, py + pad, player.x + player.w/2 - pad, py + ph - pad)
            val iterator = obstacles.iterator()
            while (iterator.hasNext()) {
                val o = iterator.next()
                val ob = RectF(o.x + 4f, o.y + 4f, o.x + o.w - 4f, o.y + o.h - 4f)
                if (RectF.intersects(pb, ob)) {
                    if (vestCharges > 0) {
                        vestCharges--
                        spawnInkBurst(o.x + o.w/2, o.y + o.h/2, 18, Color.parseColor("#7FB069"))
                        iterator.remove()
                        val cx = o.x + o.w/2; val cy = o.y + o.h/2
                        val col = if (o.kind == "spike") cMargin else cInk
                        debris.add(Debris(o.x, o.y, o.w, o.h*0.55f, 80f+Random.nextFloat()*70f, -260f-Random.nextFloat()*120f, 0f, -7f, 0.95f, 0.95f, col))
                        debris.add(Debris(o.x, cy,  o.w, o.h*0.55f, 55f+Random.nextFloat()*70f,  -70f-Random.nextFloat()*90f,  0f,  6f, 0.95f, 0.95f, col))
                        shake = 0.5f
                        glitchFlash = 0.15f
                        bannerText = "🛡️ VEST ABSORBED HIT ($vestCharges LIVES LEFT) 🛡️"
                        bannerColor = Color.parseColor("#7FB069")
                        bannerTimer = bannerMax
                    } else {
                        killPlayer(PointF(o.x + o.w/2, o.y + o.h/2))
                        break
                    }
                }
            }
        }
    }

    private fun updateEffects(dt: Float) {
        updateMeteors(dt)
        if (slashTimer > 0f) slashTimer -= dt
        if (kick > 0.1f) kick *= 0.0002f.pow(dt) else kick = 0f
        for (d in debris) {
            d.vy += 2100f * dt
            d.x += d.vx * dt - speed * dt * 0.6f
            d.y += d.vy * dt; d.rot += d.vr * dt; d.life -= dt
        }
        debris.removeAll { it.life <= 0f || it.y > H + 80f }
        for (p in ink) {
            p.vy += 1500f * dt
            p.x += p.vx * dt - speed * dt * 0.5f
            p.y += p.vy * dt; p.life -= dt
        }
        ink.removeAll { it.life <= 0f }

        if (comboTimer > 0f) {
            comboTimer -= dt
            if (comboTimer <= 0f) combo = 0
        }
        if (bannerTimer > 0f) bannerTimer -= dt

        // ragdoll integration
        for (p in ragdoll) {
            p.vy += 2200f * dt
            p.x += p.vx * dt; p.y += p.vy * dt; p.rot += p.vr * dt
            if (p.y > GROUND_Y - 2f) {
                p.y = GROUND_Y - 2f
                p.vy *= -0.35f; p.vx *= 0.7f
                if (abs(p.vy) < 40f) p.vy = 0f
                if (Random.nextFloat() < 0.3f) spawnInkBurst(p.x, p.y, 2, cMargin)
            }
            p.life -= dt
        }
    }

    // ===================== drawing =====================
    override fun onDraw(canvas: Canvas) {
        // frame timing
        val now = System.nanoTime()
        val dt = if (lastFrameNs == 0L) 0f else (now - lastFrameNs) / 1_000_000_000f
        lastFrameNs = now
        update(dt)

        // fit logical W x H into the view
        mat.setScale(width / W, height / H)
        canvas.save(); canvas.concat(mat)

        // screen shake / kick
        if (shake > 0f || kick > 0.2f) {
            val amt = shake * 6f + kick
            canvas.translate((Random.nextFloat() - 0.5f) * amt, (Random.nextFloat() - 0.5f) * amt)
        }

        drawNotebook(canvas)
        drawMeteors(canvas)
        drawClouds(canvas)
        drawGround(canvas)
        drawPickups(canvas)
        for (o in obstacles) drawObstacle(canvas, o)
        drawEffects(canvas)
        if (player.visible) drawStickman(canvas)
        drawRagdoll(canvas)
        drawEquippedSword(canvas)
        drawSlashArc(canvas)
        drawComboHUD(canvas)
        if (state == State.PLAY || state == State.DYING || state == State.DEAD) drawHUD(canvas)
        drawBanner(canvas)

        // overlays in logical space
        if (glitchFlash > 0f) {
            paintFill.color = Color.argb((0.25f * glitchFlash / 0.5f * 255).toInt().coerceIn(0,255), 216, 88, 76)
            canvas.drawRect(0f, 0f, W, H, paintFill)
        }
        if (scribbleOut > 0f) drawScribbleOut(canvas)

        if (isCelebrating) {
            drawCelebrationOverlay(canvas)
        }

        if (state == State.MENU) drawMenu(canvas)
        if (state == State.DEAD) drawGameOver(canvas)

        canvas.restore()
        postInvalidateOnAnimation()
    }

    private fun drawCelebrationOverlay(c: Canvas) {
        if (!isCelebrating) return
        
        val centerX = W / 2f
        val centerY = H / 2f - 40f
        
        c.save()
        c.translate(centerX, centerY)
        val scale = 1f + sin(shakePhase * 8f) * 0.03f
        val angle = -1.5f + cos(shakePhase * 5f) * 1.5f
        c.scale(scale, scale)
        c.rotate(angle)
        
        paintInk.color = cInk
        paintInk.style = Paint.Style.STROKE
        paintInk.strokeWidth = 3f
        
        val width = 640f
        val height = 110f
        val rect = RectF(-width/2, -height/2, width/2, height/2)
        
        paintFill.color = Color.argb(245, 244, 239, 225)
        c.drawRect(rect, paintFill)
        c.drawRect(rect, paintInk)
        
        paintInk.color = cPencil
        paintInk.strokeWidth = 1.5f
        c.drawLine(-width/2 + 6f, -height/2 + 6f, width/2 - 6f, -height/2 + 6f, paintInk)
        c.drawLine(-width/2 + 6f, height/2 - 6f, width/2 - 6f, height/2 - 6f, paintInk)
        
        paintText.color = cMargin
        paintText.textAlign = Paint.Align.CENTER
        paintText.textSize = 21f
        paintText.isFakeBoldText = true
        c.drawText("✨ TOXIC BOOTY SHAKE ✨", 0f, -18f, paintText)
        
        paintText.color = cInk
        paintText.textSize = 15f
        c.drawText(toxicMessage, 0f, 18f, paintText)
        
        paintText.color = cPencil
        paintText.textSize = 11f
        c.drawText("(Shaking it until the timer runs out...)", 0f, 42f, paintText)
        
        paintText.textAlign = Paint.Align.LEFT
        c.restore()
    }

    private fun drawNotebook(c: Canvas) {
        paintBg.color = getCurrentPaperColor()
        c.drawRect(0f, 0f, W, H, paintBg)
        // ruled lines (wobble at high corruption)
        paintInk.style = Paint.Style.STROKE; paintInk.color = getCurrentRuleColor(); paintInk.strokeWidth = 1.5f
        var y = LINE_GAP
        while (y < H) {
            val wob = if (corruption > 40f) sin(y + System.nanoTime() / 1e9f * 2f) * 1.5f else 0f
            c.drawLine(0f, y + wob, W, y - wob, paintInk)
            y += LINE_GAP
        }
        // red margin
        paintInk.color = getCurrentBloodColor(); paintInk.strokeWidth = 2f
        c.drawLine(58f, 0f, 58f, H, paintInk)
        // spiral holes
        paintFill.color = getCurrentPaperColor(); paintInk.color = cPencil; paintInk.strokeWidth = 2f
        var hy = 26f
        while (hy < H) {
            c.drawCircle(28f, hy, 7f, paintFill)
            c.drawCircle(28f, hy, 7f, paintInk)
            hy += 46f
        }
        paintInk.color = cInk
    }

    private fun drawClouds(c: Canvas) {
        paintInk.color = cPencil; paintInk.strokeWidth = 2f
        for (cl in clouds) {
            c.save(); c.translate(cl.x, cl.y); paintInk.alpha = 153
            val p = Path()
            when (cl.t) {
                0 -> { p.moveTo(0f, 8f); p.quadTo(6f, -6f, 18f, 2f); p.quadTo(34f, -8f, 40f, 6f); p.quadTo(30f, 16f, 0f, 8f); c.drawPath(p, paintInk) }
                1 -> { paintText.color = cPencil; paintText.textSize = 16f; paintText.alpha = 153; c.drawText("404", 0f, 8f, paintText); paintText.alpha = 255; paintText.color = cInk }
                else -> { p.moveTo(0f, 6f); p.quadTo(8f, -4f, 16f, 6f); p.quadTo(24f, -4f, 32f, 6f); c.drawPath(p, paintInk) }
            }
            paintInk.alpha = 255; c.restore()
        }
    }

    private fun drawGround(c: Canvas) {
        paintInk.color = cInk; paintInk.strokeWidth = 3f
        c.drawLine(0f, GROUND_Y + 1f, W, GROUND_Y + 1f, paintInk)
        paintInk.color = cPencil; paintInk.strokeWidth = 2f
        val off = (distance * 0.5f) % 40f
        var x = -off
        while (x < W) { c.drawLine(x, GROUND_Y + 8f, x + 10f, GROUND_Y + 8f, paintInk); x += 40f }
        paintInk.color = cInk
    }

    private fun drawStickman(c: Canvas) {
        val baseY = player.y
        c.save(); c.translate(player.x, 0f)
        paintInk.color = cInk; paintInk.strokeWidth = 5f

        val originalInkAlpha = paintInk.alpha
        val originalFillAlpha = paintFill.alpha
        val isGhost = ghostTimer > 0f
        if (isGhost) {
            paintInk.alpha = 110
            paintFill.alpha = 110

            // Draw a cute mystical ghostly halo around the player
            paintInk.color = Color.parseColor("#4B9CD3")
            paintInk.strokeWidth = 2f
            paintInk.alpha = (90 + (sin(System.nanoTime() / 1e8f) * 45f).toInt()).coerceIn(50, 200)
            c.drawCircle(0f, baseY - player.h/2 + 4f, 32f + sin(System.nanoTime()/1e8f)*3f, paintInk)
            paintInk.alpha = 110
            paintInk.color = cInk
            paintInk.strokeWidth = 5f
        }
        
        if (isCelebrating) {
            // Head bent forward/down (facing left)
            val headX = -18f
            val headY = baseY - 28f
            paintFill.color = cInk
            c.drawCircle(headX, headY, 9f, paintFill) // Head

            // Hips are placed to the right, wiggled intensely!
            val wiggleX = sin(shakePhase * 25f) * 11f
            val wiggleY = abs(cos(shakePhase * 25f)) * 7f
            val hipX = 12f + wiggleX
            val hipY = baseY - 24f + wiggleY

            // Body Spine: connects neck to hips
            val shoulderX = headX + 3f
            val shoulderY = headY + 5f
            c.drawLine(shoulderX, shoulderY, hipX, hipY, paintInk)

            // Arms: clutching knees in bent position
            c.drawLine(shoulderX, shoulderY, headX - 2f, baseY - 12f, paintInk)
            c.drawLine(shoulderX, shoulderY, headX + 6f, baseY - 12f, paintInk)

            // Legs: bent and shaking slightly
            c.drawLine(hipX, hipY, 20f, baseY, paintInk)
            c.drawLine(hipX, hipY, -5f, baseY, paintInk)

            // THE BUTT! Draw two adorable wiggling white-filled, ink-outlined buttocks on the right of the hip!
            val paintButtBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = cPaper; style = Paint.Style.FILL }
            val paintButtInk = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = cInk; style = Paint.Style.STROKE; strokeWidth = 3.5f
                strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
            }

            // Left Cheek
            val lcx = hipX + 6f
            val lcy = hipY + 2f
            c.drawCircle(lcx, lcy, 7.5f, paintButtBg)
            c.drawCircle(lcx, lcy, 7.5f, paintButtInk)

            // Right Cheek (slightly overlapping and higher)
            val rcx = hipX + 11.5f
            val rcy = hipY - 2.5f
            c.drawCircle(rcx, rcy, 7.5f, paintButtBg)
            c.drawCircle(rcx, rcy, 7.5f, paintButtInk)

            // Butt crack / details (hilarious ink curve)
            val crackPath = Path()
            crackPath.moveTo(hipX + 8.5f, hipY + 1.5f)
            crackPath.quadTo(hipX + 10f, hipY, hipX + 9.5f, hipY - 2.5f)
            c.drawPath(crackPath, paintButtInk)

            // Movement motion lines to make the vibration/shake extremely obvious!
            val lineAlpha = (150 + sin(shakePhase * 50f) * 105f).toInt().coerceIn(0, 255)
            paintButtInk.color = cMargin
            paintButtInk.alpha = lineAlpha
            paintButtInk.strokeWidth = 2f
            // Left shake lines
            c.drawLine(hipX + 18f, hipY - 10f, hipX + 23f, hipY - 8f, paintButtInk)
            c.drawLine(hipX + 20f, hipY, hipX + 26f, hipY + 2f, paintButtInk)
            c.drawLine(hipX + 17f, hipY + 10f, hipX + 22f, hipY + 12f, paintButtInk)

            paintInk.alpha = originalInkAlpha
            paintFill.alpha = originalFillAlpha
            c.restore()
            return
        }

        // armed aura (pulsing red ring when sword loaded)
        if (swordCharges > 0) {
            paintInk.color = cMargin; paintInk.strokeWidth = 2f; paintInk.alpha = (120 + (sin(armAura) * 60f).toInt()).coerceIn(80, 200)
            c.drawCircle(0f, baseY - player.h/2 + 4f, 30f, paintInk)
            paintInk.alpha = isGhost.let { if (it) 110 else 255 }; paintInk.color = cInk; paintInk.strokeWidth = 5f
        }
        if (player.ducking && player.onGround) {
            val headX = 14f; val headY = baseY - 26f
            paintFill.color = cInk; c.drawCircle(headX, headY, 9f, paintFill)

            if (vestCharges > 0) {
                val originalColor = paintInk.color
                val originalWidth = paintInk.strokeWidth
                val originalCap = paintInk.strokeCap
                paintInk.color = Color.parseColor("#7FB069")
                paintInk.strokeWidth = 9.5f
                paintInk.strokeCap = Paint.Cap.ROUND
                c.drawLine(headX, headY + 9f, -6f, baseY - 14f, paintInk)

                // outline
                paintInk.color = cInk
                paintInk.strokeWidth = 2f
                c.drawLine(headX - 3f, headY + 11f, -6f - 3f, baseY - 12f, paintInk)
                c.drawLine(headX + 3f, headY + 11f, -6f + 3f, baseY - 12f, paintInk)

                paintInk.color = originalColor
                paintInk.strokeWidth = originalWidth
                paintInk.strokeCap = originalCap
            }

            c.drawLine(headX, headY + 9f, -6f, baseY - 14f, paintInk)
            c.drawLine(-6f, baseY - 14f, 2f, baseY, paintInk)
            c.drawLine(-6f, baseY - 14f, -14f, baseY, paintInk)
            c.drawLine(2f, baseY - 22f, 20f, baseY - 20f, paintInk)
            c.drawLine(2f, baseY - 22f, 16f, baseY - 12f, paintInk)

            paintInk.alpha = originalInkAlpha
            paintFill.alpha = originalFillAlpha
            c.restore(); return
        }
        val headY = baseY - player.h
        paintFill.color = cInk; c.drawCircle(0f, headY, 9f, paintFill)
        val hip = baseY - 22f

        if (vestCharges > 0) {
            val originalColor = paintInk.color
            val originalWidth = paintInk.strokeWidth
            val originalCap = paintInk.strokeCap
            paintInk.color = Color.parseColor("#7FB069")
            paintInk.strokeWidth = 10f
            paintInk.strokeCap = Paint.Cap.ROUND
            c.drawLine(0f, headY + 11f, 0f, hip - 2f, paintInk)

            // Outline around it
            paintInk.color = cInk
            paintInk.strokeWidth = 2f
            paintInk.style = Paint.Style.STROKE
            c.drawRect(-4.5f, headY + 11f, 4.5f, hip - 2f, paintInk)

            // Straps/lines
            c.drawLine(-4.5f, headY + 16f, 4.5f, headY + 16f, paintInk)
            c.drawLine(-4.5f, headY + 22f, 4.5f, headY + 22f, paintInk)

            paintInk.color = originalColor
            paintInk.strokeWidth = originalWidth
            paintInk.strokeCap = originalCap
            paintInk.style = Paint.Style.STROKE
        }

        c.drawLine(0f, headY + 9f, 0f, hip, paintInk)
        if (!player.onGround) {
            c.drawLine(0f, headY + 14f, 16f, headY + 6f, paintInk)
            c.drawLine(0f, headY + 14f, -15f, headY + 10f, paintInk)
            c.drawLine(0f, hip, 12f, hip + 6f, paintInk)
            c.drawLine(0f, hip, -10f, hip + 14f, paintInk)
        } else {
            val a = sin(player.runPhase) * 0.9f
            val shoulder = headY + 15f
            c.drawLine(0f, shoulder,  16f*cos(a),  shoulder + 18f*abs(sin(a)) + 6f, paintInk)
            c.drawLine(0f, shoulder, -16f*cos(a),  shoulder + 18f*abs(sin(a + 1f)) + 6f, paintInk)
            c.drawLine(0f, hip,  18f*sin(player.runPhase), baseY - max(0f, 8f*cos(player.runPhase)), paintInk)
            c.drawLine(0f, hip, -18f*sin(player.runPhase), baseY - max(0f, 8f*cos(player.runPhase + PI.toFloat())), paintInk)
        }

        paintInk.alpha = originalInkAlpha
        paintFill.alpha = originalFillAlpha
        c.restore()
    }

    private fun drawObstacle(c: Canvas, o: Obstacle) {
        c.save(); c.translate(o.x, o.y); paintInk.color = cInk; paintInk.strokeWidth = 4f
        when (o.kind) {
            "spike" -> {
                paintInk.color = cMargin
                val p = Path()
                p.moveTo(0f, o.h); p.lineTo(o.w*0.3f, 0f); p.lineTo(o.w*0.5f, o.h); p.lineTo(o.w*0.7f, 0f); p.lineTo(o.w, o.h)
                c.drawPath(p, paintInk)
            }
            "cone" -> {
                val p = Path(); p.moveTo(o.w/2, 0f); p.lineTo(0f, o.h); p.lineTo(o.w, o.h); p.close(); c.drawPath(p, paintInk)
                c.drawLine(o.w*0.28f, o.h*0.5f, o.w*0.72f, o.h*0.5f, paintInk)
                c.drawLine(o.w*0.32f, o.h*0.72f, o.w*0.42f, o.h*0.78f, paintInk)
                c.drawLine(o.w*0.68f, o.h*0.72f, o.w*0.58f, o.h*0.78f, paintInk)
            }
            "chicken" -> {
                val rf = RectF(o.w*0.13f, o.h*0.15f, o.w*0.77f, o.h*0.95f)
                c.drawOval(rf, paintInk)
                c.drawCircle(o.w*0.78f, o.h*0.32f, 5f, paintInk)
                c.drawLine(o.w*0.88f, o.h*0.32f, o.w + 4f, o.h*0.36f, paintInk)
                paintInk.color = cMargin; c.drawLine(o.w*0.78f, o.h*0.18f, o.w*0.74f, o.h*0.05f, paintInk)
                paintInk.color = cInk
                c.drawLine(o.w*0.4f, o.h, o.w*0.4f, o.h+6f, paintInk)
                c.drawLine(o.w*0.55f, o.h, o.w*0.55f, o.h+6f, paintInk)
            }
            "worker" -> {
                paintFill.color = cInk; c.drawCircle(o.w/2, 8f, 7f, paintFill)
                c.drawLine(o.w/2, 15f, o.w/2, o.h - 16f, paintInk)
                c.drawLine(o.w/2, o.h-16f, 2f, o.h, paintInk)
                c.drawLine(o.w/2, o.h-16f, o.w-2f, o.h, paintInk)
                c.drawLine(o.w/2, 20f, 0f, 28f, paintInk)
                c.drawLine(o.w/2, 20f, o.w, 30f, paintInk)
                paintInk.color = cMargin
                val tie = Path(); tie.moveTo(o.w/2, 16f); tie.lineTo(o.w/2-3, 26f); tie.lineTo(o.w/2, 30f); tie.lineTo(o.w/2+3, 26f); tie.close()
                c.drawPath(tie, paintInk); paintInk.color = cInk
            }
            "plane" -> {
                val p = Path(); p.moveTo(0f, o.h/2); p.lineTo(o.w, 0f); p.lineTo(o.w*0.5f, o.h/2); p.lineTo(o.w, o.h); p.close()
                c.drawPath(p, paintInk)
                c.drawLine(o.w*0.5f, o.h/2, o.w*0.55f, o.h*0.2f, paintInk)
            }
        }
        c.restore()
    }

    private fun drawSaber(c: Canvas, x: Float, y: Float, scale: Float, angle: Float) {
        c.save(); c.translate(x, y); c.rotate(angle * 180f / PI.toFloat()); c.scale(scale, scale)
        paintInk.color = cInk; paintInk.strokeWidth = 4f
        c.drawLine(-15f, 9f, -6f, 2f, paintInk)         // grip
        c.drawLine(-10f, -2f, -2f, 7f, paintInk)         // crossguard
        paintInk.strokeWidth = 5f
        val blade = Path(); blade.moveTo(-6f, 2f); blade.quadTo(16f, -8f, 32f, -1f); c.drawPath(blade, paintInk)
        paintInk.color = cMargin; paintInk.strokeWidth = 2f
        val edge = Path(); edge.moveTo(-3f, 4f); edge.quadTo(15f, -3f, 29f, 2f); c.drawPath(edge, paintInk)
        paintInk.color = cInk; c.restore()
    }

    private fun drawPickups(c: Canvas) {
        for (s in pickups) {
            val sy = s.y + sin(s.bob) * 6f
            c.save(); c.translate(s.x, sy)
            when (s.kind) {
                "sword" -> {
                    paintInk.color = cHilite; paintInk.strokeWidth = 3f; paintInk.alpha = 217
                    c.drawCircle(0f, 0f, 18f, paintInk); paintInk.alpha = 255
                    drawSaber(c, -6f, 4f, 0.85f, -0.5f)
                    paintInk.color = cHilite; paintInk.strokeWidth = 2f
                    c.drawLine(15f, -15f, 22f, -22f, paintInk)
                    c.drawLine(-17f, 13f, -23f, 19f, paintInk)
                }
                "vest" -> {
                    val cVestBg = Color.parseColor("#7FB069")
                    paintInk.color = cVestBg; paintInk.strokeWidth = 3f; paintInk.alpha = 217
                    c.drawCircle(0f, 0f, 18f, paintInk); paintInk.alpha = 255
                    paintInk.color = cInk; paintInk.strokeWidth = 3.5f; paintInk.style = Paint.Style.STROKE
                    val path = Path()
                    path.moveTo(-8f, -10f)
                    path.lineTo(8f, -10f)
                    path.lineTo(11f, -4f)
                    path.lineTo(11f, 4f)
                    path.lineTo(0f, 12f)
                    path.lineTo(-11f, 4f)
                    path.lineTo(-11f, -4f)
                    path.close()
                    c.drawPath(path, paintInk)
                    c.drawLine(-8f, -2f, 8f, -2f, paintInk)
                    c.drawLine(-8f, 3f, 8f, 3f, paintInk)
                }
                "ghost" -> {
                    val cGhostBg = Color.parseColor("#4B9CD3")
                    paintInk.color = cGhostBg; paintInk.strokeWidth = 3f; paintInk.alpha = 217
                    c.drawCircle(0f, 0f, 18f, paintInk); paintInk.alpha = 255
                    paintInk.color = cInk; paintInk.strokeWidth = 2.5f; paintInk.style = Paint.Style.STROKE
                    val path = Path()
                    path.moveTo(-8f, 6f)
                    path.lineTo(-8f, -4f)
                    path.quadTo(-8f, -12f, 0f, -12f)
                    path.quadTo(8f, -12f, 8f, -4f)
                    path.lineTo(8f, 6f)
                    path.lineTo(5f, 3f)
                    path.lineTo(2f, 6f)
                    path.lineTo(-1f, 3f)
                    path.lineTo(-4f, 6f)
                    path.close()
                    c.drawPath(path, paintInk)
                    paintFill.color = cInk
                    c.drawCircle(-3f, -4f, 2f, paintFill)
                    c.drawCircle(3f, -4f, 2f, paintFill)
                }
            }
            paintInk.color = cInk; paintInk.style = Paint.Style.STROKE
            c.restore()
        }
    }

    private fun drawEquippedSword(c: Canvas) {
        if (swordCharges <= 0 || state != State.PLAY) return
        val handX = player.x + 9f
        val handY = if (player.ducking) player.y - 18f else player.y - 26f
        val ang = if (slashTimer > 0f) { val t = 1f - slashTimer / 0.22f; -1.3f + t * 2.4f }
                  else -0.55f + sin(System.nanoTime() / 1e9f * 4f) * 0.06f
        drawSaber(c, handX, handY, 1f, ang)
    }

    private fun drawSlashArc(c: Canvas) {
        if (slashTimer <= 0f) return
        val t = 1f - slashTimer / 0.22f
        val cx = player.x + 28f; val cy = GROUND_Y - 46f
        val a0 = -1.3f + t * 0.7f
        val a0deg = a0 * 180f / PI.toFloat()
        val sweep = 1.7f * 180f / PI.toFloat()
        paintInk.style = Paint.Style.STROKE
        paintInk.color = getCurrentBloodColor(); paintInk.strokeWidth = 6f
        paintInk.alpha = (max(0f, 1f - t) * 255).toInt().coerceIn(0, 255)
        c.drawArc(RectF(cx-62f, cy-62f, cx+62f, cy+62f), a0deg, sweep, false, paintInk)
        paintInk.color = cInk; paintInk.strokeWidth = 2f
        c.drawArc(RectF(cx-62f, cy-62f, cx+62f, cy+62f), a0deg, sweep, false, paintInk)
        paintInk.alpha = 255
    }

    private fun drawEffects(c: Canvas) {
        for (p in ink) {
            paintFill.color = if (p.col == cMargin) getCurrentBloodColor() else p.col
            paintFill.alpha = (max(0f, p.life / p.max) * 255).toInt().coerceIn(0, 255)
            c.drawCircle(p.x, p.y, p.r, paintFill)
        }
        paintFill.alpha = 255
        for (d in debris) {
            c.save()
            val a = (max(0f, d.life / d.max) * 255).toInt().coerceIn(0, 255)
            c.translate(d.x + d.w/2, d.y + d.h/2); c.rotate(d.rot * 180f / PI.toFloat())
            paintInk.color = if (d.col == cMargin) getCurrentBloodColor() else d.col; paintInk.strokeWidth = 4f; paintInk.alpha = a
            val p = Path()
            p.moveTo(-d.w/2, -d.h/2); p.lineTo(d.w*0.12f, -d.h*0.28f); p.lineTo(d.w/2, -d.h/2+2f)
            p.lineTo(d.w*0.28f, d.h/2); p.lineTo(-d.w/2+2f, d.h*0.3f); p.close()
            c.drawPath(p, paintInk)
            paintInk.alpha = 255; paintInk.color = cInk
            c.restore()
        }
    }

    private fun drawRagdoll(c: Canvas) {
        if (ragdoll.isEmpty()) return
        paintInk.color = cInk
        for (p in ragdoll) {
            c.save(); c.translate(p.x, p.y); c.rotate(p.rot * 180f / PI.toFloat())
            when (p.kind) {
                "head" -> {
                    paintFill.color = cInk; c.drawCircle(0f, 0f, p.len, paintFill)
                    paintFill.color = getCurrentPaperColor(); c.drawCircle(-3f, -2f, 1.2f, paintFill); c.drawCircle(3f, -2f, 1.2f, paintFill)
                }
                "torso" -> {
                    paintInk.color = cInk; paintInk.strokeWidth = 6f
                    c.drawLine(0f, -p.len/2, 0f, p.len/2, paintInk)
                    paintInk.color = getCurrentBloodColor(); paintInk.strokeWidth = 4f
                    c.drawLine(-3f, -p.len/2 - 1f, 3f, -p.len/2 - 1f, paintInk)
                }
                else -> {
                    paintInk.color = cInk; paintInk.strokeWidth = 5f
                    c.drawLine(0f, 0f, p.len, 0f, paintInk)
                    paintInk.color = getCurrentBloodColor(); paintInk.strokeWidth = 3f
                    c.drawLine(-2f, 0f, 2f, 0f, paintInk)
                }
            }
            paintInk.color = cInk; c.restore()
        }
    }

    private fun drawComboHUD(c: Canvas) {
        if (combo < 2 || state != State.PLAY) return
        val x = W/2; val y = 30f
        val t = (comboTimer / COMBO_WINDOW).coerceIn(0f, 1f)
        paintText.color = if (combo >= 3) getCurrentBloodColor() else cInk
        paintText.textSize = 30f; paintText.textAlign = Paint.Align.CENTER
        c.drawText("${combo}x", x, y, paintText)
        paintInk.color = cInk; paintInk.strokeWidth = 2f
        c.drawLine(x - 40f, y + 12f, x - 40f + 80f * t, y + 12f, paintInk)
        paintText.textAlign = Paint.Align.LEFT
    }

    private fun drawBanner(c: Canvas) {
        if (bannerTimer <= 0f || bannerText.isEmpty()) return
        val t = bannerTimer / bannerMax  // 1 -> 0
        val pop = 1f - t
        val scale = 0.6f + pop * 0.6f + (1f - t) * 0.05f
        c.save(); c.translate(W/2, H/2 - 30f); c.rotate(-3f); c.scale(scale, scale)
        paintText.textAlign = Paint.Align.CENTER; paintText.textSize = 52f
        // outline
        paintText.style = Paint.Style.STROKE; paintText.strokeWidth = 8f; paintText.color = cInk
        paintText.alpha = (min(1f, t * 2f) * 255).toInt().coerceIn(0, 255)
        c.drawText(bannerText, 0f, 0f, paintText)
        paintText.style = Paint.Style.FILL; paintText.color = bannerColor
        c.drawText(bannerText, 0f, 0f, paintText)
        paintText.alpha = 255; paintText.textAlign = Paint.Align.LEFT
        c.restore()
    }

    private fun drawHUD(c: Canvas) {
        val sc = (distance / 10f).toInt()
        paintText.color = cInk; paintText.textAlign = Paint.Align.RIGHT; paintText.textSize = 26f
        c.drawText(sc.toString().padStart(5, '0'), W - 18f, 32f, paintText)
        paintText.color = cPencil; paintText.textSize = 15f
        c.drawText("best $best", W - 18f, 56f, paintText)
        // corruption meter
        paintText.textAlign = Paint.Align.LEFT
        paintText.color = cPencil; paintText.textSize = 14f
        c.drawText("REALITY CORRUPTION", 74f, 22f, paintText)
        paintInk.color = cInk; paintInk.strokeWidth = 2f; paintInk.style = Paint.Style.STROKE
        c.drawRect(74f, 30f, 74f + 180f, 30f + 12f, paintInk)
        paintFill.color = if (corruption > 60f) getCurrentBloodColor() else cHilite
        c.drawRect(76f, 32f, 76f + 176f * (corruption / 100f), 40f, paintFill)

        // Draw Sketchy Pause Button
        if (state == State.PLAY) {
            val px = 550f
            val py = 35f
            c.save(); c.translate(px, py)
            paintInk.color = cPencil
            paintInk.strokeWidth = 2f
            paintInk.style = Paint.Style.STROKE
            c.drawCircle(0f, 0f, 16f, paintInk)
            
            // Sketch vertical pause lines
            paintInk.color = cInk
            paintInk.strokeWidth = 3f
            c.drawLine(-4f, -6f, -4f, 6f, paintInk)
            c.drawLine(4f, -6f, 4f, 6f, paintInk)
            c.restore()
            
            // Draw pencil caption
            paintText.color = cPencil
            paintText.textSize = 10f
            paintText.textAlign = Paint.Align.CENTER
            c.drawText("PAUSE", px, py + 26f, paintText)
            paintText.textAlign = Paint.Align.LEFT
        }

        // bulletproof vest charges remaining
        if (vestCharges > 0) {
            val vx = 280f; val vy = 35f
            c.save(); c.translate(vx, vy)
            val cVestBg = Color.parseColor("#7FB069")
            paintFill.color = cVestBg
            c.drawCircle(0f, 0f, 13f, paintFill)
            
            paintInk.color = cInk; paintInk.strokeWidth = 2f; paintInk.style = Paint.Style.STROKE
            val path = Path()
            path.moveTo(-6f, -7f)
            path.lineTo(6f, -7f)
            path.lineTo(8f, -2f)
            path.lineTo(8f, 3f)
            path.lineTo(0f, 9f)
            path.lineTo(-8f, 3f)
            path.lineTo(-8f, -2f)
            path.close()
            c.drawPath(path, paintInk)
            c.restore()
            
            paintText.color = cVestBg; paintText.textSize = 18f; paintText.textAlign = Paint.Align.LEFT
            paintText.isFakeBoldText = true
            c.drawText("VEST x$vestCharges", vx + 18f, vy + 6f, paintText)
            paintText.isFakeBoldText = false
        }
        
        // ghost mode timer
        if (ghostTimer > 0f) {
            val gx = if (vestCharges > 0) 412f else 280f
            val gy = 35f
            c.save(); c.translate(gx, gy)
            val cGhostBg = Color.parseColor("#4B9CD3")
            paintFill.color = cGhostBg
            c.drawCircle(0f, 0f, 13f, paintFill)
            
            paintInk.color = cInk; paintInk.strokeWidth = 1.8f; paintInk.style = Paint.Style.STROKE
            val path = Path()
            path.moveTo(-5f, 4f)
            path.lineTo(-5f, -3f)
            path.quadTo(-5f, -8f, 0f, -8f)
            path.quadTo(5f, -8f, 5f, -3f)
            path.lineTo(5f, 4f)
            path.lineTo(3f, 2f)
            path.lineTo(1f, 4f)
            path.lineTo(-1f, 2f)
            path.lineTo(-3f, 4f)
            path.close()
            c.drawPath(path, paintInk)
            c.restore()
            
            paintText.color = cGhostBg; paintText.textSize = 18f; paintText.textAlign = Paint.Align.LEFT
            paintText.isFakeBoldText = true
            c.drawText("GHOST ${"%.1f".format(ghostTimer)}s", gx + 18f, gy + 6f, paintText)
            paintText.isFakeBoldText = false
        }

        // sword charges
        if (swordCharges > 0) {
            c.save(); c.translate(W - 150f, 76f); drawSaber(c, 0f, 0f, 0.9f, -0.4f); c.restore()
            paintText.color = getCurrentBloodColor(); paintText.textSize = 22f
            c.drawText("x$swordCharges", W - 126f, 82f, paintText)
        }
        // hint: auto-slash
        if (swordCharges > 0) {
            paintText.color = getCurrentBloodColor(); paintText.textSize = 13f; paintText.textAlign = Paint.Align.CENTER
            c.drawText("⚔ AUTO-SLASH ARMED", W/2f, H - 14f, paintText)
            paintText.textAlign = Paint.Align.LEFT
        }
    }

    private fun drawMenu(c: Canvas) {
        val bgPaper = getCurrentPaperColor()
        val r = Color.red(bgPaper)
        val g = Color.green(bgPaper)
        val b = Color.blue(bgPaper)
        // Draw elegant paper overlay
        paintFill.color = Color.argb(240, r, g, b)
        c.drawRect(0f, 0f, W, H, paintFill)

        // Draw hand-sketched notebook border
        paintInk.color = cPencil
        paintInk.strokeWidth = 2.5f
        paintInk.style = Paint.Style.STROKE
        c.drawRect(20f, 20f, W - 20f, H - 20f, paintInk)
        c.drawRect(24f, 24f, W - 24f, H - 24f, paintInk)

        // Game Title: STICK CHAOS (Sketched Double Layer)
        paintText.textAlign = Paint.Align.CENTER
        paintText.isFakeBoldText = true
        
        // 3D Shadow Layer
        paintText.textSize = 52f
        paintText.color = getCurrentBloodColor()
        c.drawText("STICK CHAOS", W/2f + 4f, 74f, paintText)
        
        // Main Text Layer
        paintText.color = cInk
        c.drawText("STICK CHAOS", W/2f, 70f, paintText)
        
        // Tagline
        paintText.textSize = 16f
        paintText.color = cPencil
        paintText.isFakeBoldText = false
        c.drawText("everything is wrong, but somehow you run", W/2f, 102f, paintText)

        // Divider
        paintInk.color = cInk
        paintInk.strokeWidth = 2f
        c.drawLine(W/2f - 180f, 118f, W/2f + 180f, 118f, paintInk)

        // Best Record Card
        if (best > 0) {
            val recX = W/2f
            val recY = 146f
            paintText.textSize = 18f
            paintText.color = cHilite
            paintText.isFakeBoldText = true
            c.drawText("👑 BEST RECORD: $best PTS", recX, recY, paintText)
            paintText.isFakeBoldText = false
        }

        // Left Side panel: Controls
        val leftX = 60f
        paintText.textAlign = Paint.Align.LEFT
        paintText.textSize = 15f
        paintText.color = cInk
        paintText.isFakeBoldText = true
        c.drawText("🕹️ HOW TO PLAY", leftX, 180f, paintText)
        paintText.isFakeBoldText = false
        paintText.color = cPencil
        paintText.textSize = 13f
        c.drawText("• Tap top-half of screen to JUMP", leftX, 210f, paintText)
        c.drawText("• Hold bottom-half to DUCK", leftX, 235f, paintText)
        c.drawText("• Saber auto-slices targets", leftX, 260f, paintText)

        // Right Side panel: Pickups Legend
        val rightX = W - 430f
        paintText.textAlign = Paint.Align.LEFT
        paintText.textSize = 15f
        paintText.color = cInk
        paintText.isFakeBoldText = true
        c.drawText("✨ CHAOS POWER-UPS", rightX, 180f, paintText)
        paintText.isFakeBoldText = false
        paintText.textSize = 13f
        
        // Saber list item
        paintText.color = cHilite
        c.drawText("⚔ Saber", rightX, 210f, paintText)
        paintText.color = cPencil
        c.drawText("   : Arms you with auto-slice combo protection", rightX + 60f, 210f, paintText)
        
        // Vest list item
        paintText.color = Color.parseColor("#7FB069")
        c.drawText("🛡 Vest", rightX, 235f, paintText)
        paintText.color = cPencil
        c.drawText("   : Absorbs 2 collision impacts", rightX + 60f, 235f, paintText)
        
        // Ghost list item
        paintText.color = Color.parseColor("#4B9CD3")
        c.drawText("👻 Ghost", rightX, 260f, paintText)
        paintText.color = cPencil
        c.drawText("   : 10s of phase-through invincibility", rightX + 60f, 260f, paintText)

        // Center Button: "TAP TO RUN" with interactive pulsating drawing effect
        val btnY = 312f
        val pulse = sin(System.nanoTime() / 1e8f) * 0.05f
        paintText.textAlign = Paint.Align.CENTER
        paintText.textSize = 21f + pulse * 15f
        paintText.color = getCurrentBloodColor()
        paintText.isFakeBoldText = true
        
        // Let's draw a nice hand-drawn bubble around "TAP TO RUN"
        val btnW = 180f + pulse * 12f
        val btnH = 36f
        val btnRect = RectF(W/2f - btnW/2f, btnY - btnH/2f - 8f, W/2f + btnW/2f, btnY + btnH/2f - 4f)
        paintInk.color = getCurrentBloodColor()
        paintInk.strokeWidth = 2.5f
        c.drawRoundRect(btnRect, 8f, 8f, paintInk)
        
        c.drawText("TAP TO RUN", W/2f, btnY, paintText)
        paintText.isFakeBoldText = false
        paintText.textAlign = Paint.Align.LEFT
    }

    private fun drawGameOver(c: Canvas) {
        val bgPaper = getCurrentPaperColor()
        val r = Color.red(bgPaper)
        val g = Color.green(bgPaper)
        val b = Color.blue(bgPaper)
        paintFill.color = Color.argb(220, r, g, b); c.drawRect(0f, 0f, W, H, paintFill)
        paintText.color = getCurrentBloodColor(); paintText.textAlign = Paint.Align.CENTER; paintText.textSize = 30f
        c.drawText(deathMsg, W/2, H/2 - 30f, paintText)
        paintText.color = cInk; paintText.textSize = 18f
        c.drawText("distance ${(distance/10f).toInt()}  ·  best $best", W/2, H/2 + 4f, paintText)
        paintText.textSize = 22f
        c.drawText("TAP TO RETRY", W/2, H/2 + 44f, paintText)
        paintText.textAlign = Paint.Align.LEFT
    }

    private fun drawScribbleOut(c: Canvas) {
        paintInk.color = cInk; paintInk.style = Paint.Style.STROKE
        paintInk.strokeWidth = 6f
        paintInk.alpha = (0.6f * scribbleOut * 255).toInt().coerceIn(0, 255)
        val lines = 14
        for (i in 0 until lines) {
            val y = (H / lines) * i + sin(i * 1.7f) * 6f
            c.drawLine(0f, y, W * scribbleOut, y + if (i % 2 == 0) -6f else 8f, paintInk)
        }
        paintInk.alpha = 255
    }
}
