package com.example.ai

import android.graphics.Bitmap
import android.graphics.Color
import com.example.physics.AimDetectionResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Ultra-fast (<15ms) on-device computer-vision detector tailored specifically for Dunk Shot's
 * geometry and colors:
 * - Basketball sitting inside its current hoop (orange circular blob surrounded by gray/red rim)
 * - Empty target hoop (wide red-orange oval rim, optionally with a vertical backboard or star)
 *
 * Returns null if the scene uses a custom ball skin, heavy fire-trail effects, or is not recognized,
 * allowing seamless fallback to Gemini Vision AI.
 */
object DunkShotShapeDetector {

    private data class Component(
        val count: Int,
        val minX: Int,
        val maxX: Int,
        val minY: Int,
        val maxY: Int,
        val sumX: Long,
        val sumY: Long,
        val pixels: IntArray
    ) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
        val centerX: Float get() = sumX.toFloat() / count.toFloat()
        val centerY: Float get() = sumY.toFloat() / count.toFloat()
    }

    private data class RimCandidate(
        val normX: Float,
        val normY: Float,
        val angleDeg: Float,
        val score: Float
    )

    fun detect(bitmap: Bitmap): AimDetectionResult? {
        if (bitmap.width < 120 || bitmap.height < 180) return null

        val targetW = 180
        val step = max(1, bitmap.width / targetW)
        val gw = bitmap.width / step
        val gh = bitmap.height / step
        if (gw < 80 || gh < 120) return null

        val pixels = IntArray(gw * gh)
        val rowPixels = IntArray(bitmap.width)
        for (gy in 0 until gh) {
            val sy = gy * step
            bitmap.getPixels(rowPixels, 0, bitmap.width, 0, sy, bitmap.width, 1)
            val base = gy * gw
            for (gx in 0 until gw) {
                pixels[base + gx] = rowPixels[gx * step]
            }
        }
        return detectFromGrid(pixels, gw, gh)
    }

    fun detectFromGrid(pixels: IntArray, gw: Int, gh: Int): AimDetectionResult? {
        if (gw < 80 || gh < 120 || pixels.size < gw * gh) return null

        // Playfield bounds: skip top HUD (pause, stars, score) and bottom edge
        val yStart = (gh * 0.13f).toInt()
        val yEnd = (gh * 0.89f).toInt()
        val xStart = (gw * 0.03f).toInt()
        val xEnd = (gw * 0.97f).toInt()

        var bgCount = 0
        var totalSampled = 0

        val rimMask = BooleanArray(gw * gh)
        val ballMask = BooleanArray(gw * gh)
        val grayMask = BooleanArray(gw * gh)

        for (gy in yStart until yEnd) {
            val rowOffset = gy * gw
            for (gx in xStart until xEnd) {
                val idx = rowOffset + gx
                val c = pixels[idx]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))

                totalSampled++
                // Light gray/cream classic Dunk Shot background or dark night background
                if ((maxC - minC) <= 22 && (minC >= 195 || maxC <= 55)) {
                    bgCount++
                }

                // Target hoop red-orange rim (#E85234 / #FF4A2A)
                if (r >= 180 && (r - b) >= 85 && (r - g) >= 46 && g in 32..145) {
                    rimMask[idx] = true
                }

                // Classic basketball warm orange (#EB7618 / #FF8C1A), excludes bright yellow stars
                if (r >= 185 && g in 75..178 && b <= 78 && (r - b) >= 115) {
                    val grRatio = g.toFloat() / r.toFloat()
                    if (grRatio in 0.36f..0.72f) {
                        ballMask[idx] = true
                    }
                }

                // Gray hoop rim (#858585..#B8B8B8)
                if ((maxC - minC) <= 22 && r in 115..192) {
                    grayMask[idx] = true
                }
            }
        }

        if (totalSampled == 0 || bgCount.toFloat() / totalSampled.toFloat() < 0.55f) {
            return null
        }

        val rimComponents = extractComponents(rimMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = 14)
        val ballComponents = extractComponents(ballMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = 28)

        if (rimComponents.isEmpty() || ballComponents.isEmpty()) {
            return null
        }

        // 1. Score basketball candidates (compact circle, not tiny aiming dots, not huge fire streak)
        val bestBall = ballComponents
            .mapNotNull { comp ->
                val aspect = comp.width.toFloat() / comp.height.toFloat().coerceAtLeast(1f)
                val normW = comp.width.toFloat() / gw.toFloat()
                val normH = comp.height.toFloat() / gh.toFloat()
                if (aspect !in 0.55f..1.75f) return@mapNotNull null
                if (normW !in 0.045f..0.22f || normH !in 0.022f..0.14f) return@mapNotNull null

                // Check nearby gray rim or orange rim around this ball (confirms it is seated in a hoop)
                val nearbyRimScore = countSurroundingRimSupport(
                    comp.centerX.toInt(),
                    comp.centerY.toInt(),
                    radius = (gw * 0.085f).toInt(),
                    gw = gw,
                    gh = gh,
                    grayMask = grayMask,
                    rimMask = rimMask
                )
                val areaTarget = (gw * 0.095f) * (gw * 0.095f) * 0.7f
                val sizeScore = 1f - (abs(comp.count - areaTarget) / (areaTarget * 2.5f)).coerceIn(0f, 0.7f)
                val totalScore = sizeScore + (nearbyRimScore.coerceAtMost(40) / 40f) * 1.2f
                comp to totalScore
            }
            .maxByOrNull { it.second }
            ?.first ?: return null

        val ballNormX = (bestBall.centerX / gw.toFloat()).coerceIn(0.04f, 0.96f)
        val ballNormY = (bestBall.centerY / gh.toFloat()).coerceIn(0.08f, 0.92f)

        // 2. Find target red-orange hoop rims (handles attached vertical backboard bar!)
        val rimCandidates = rimComponents.mapNotNull { comp ->
            extractRimFromComponent(comp, gw, gh)
        }.filter { rim ->
            // Must NOT be the hoop currently holding the ball (important at score 0 when both rims are red)
            val dist = hypot(rim.normX - ballNormX, rim.normY - ballNormY)
            dist >= 0.14f
        }

        val targetRim = rimCandidates.maxByOrNull { it.score } ?: return null

        val note = when {
            abs(targetRim.angleDeg) >= 12f -> "سلة مائلة — صوّب على امتداد القوس الشفاف"
            targetRim.normY < ballNormY - 0.25f -> "سلة مرتفعة — اسحب بقوة لمطابقة القوس"
            else -> "تم رصد الكرة والسلة بدقة الشكل"
        }

        return AimDetectionResult(
            gameDetected = true,
            ballX = ballNormX,
            ballY = ballNormY,
            hoopX = targetRim.normX,
            hoopY = targetRim.normY,
            hoopAngleDeg = targetRim.angleDeg,
            recommendedArcHeight = if (abs(targetRim.angleDeg) > 10f) 0.96f else 0.85f,
            confidence = 0.93f,
            shotNote = note
        )
    }

    private fun extractRimFromComponent(comp: Component, gw: Int, gh: Int): RimCandidate? {
        // Count pixels per row inside the component so an attached vertical backboard bar
        // doesn't skew the horizontal oval rim's center Y or width.
        val rowCounts = IntArray(comp.height)
        val rowMinX = IntArray(comp.height) { Int.MAX_VALUE }
        val rowMaxX = IntArray(comp.height) { Int.MIN_VALUE }

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            rowCounts[ry]++
            if (px < rowMinX[ry]) rowMinX[ry] = px
            if (px > rowMaxX[ry]) rowMaxX[ry] = px
        }

        val maxRowWidth = (0 until comp.height).maxOfOrNull { ry ->
            if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
        } ?: 0

        if (maxRowWidth < (gw * 0.105f).toInt()) return null

        // Keep rows belonging to the horizontal oval rim (width >= 45% of widest row)
        val rimThreshold = (maxRowWidth * 0.45f).toInt().coerceAtLeast(4)
        var rimSumX = 0L
        var rimSumY = 0L
        var rimCount = 0
        var leftSumY = 0L
        var leftCount = 0
        var rightSumY = 0L
        var rightCount = 0
        var rimMinX = Int.MAX_VALUE
        var rimMaxX = Int.MIN_VALUE

        for (ry in 0 until comp.height) {
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
                if (rowMinX[ry] < rimMinX) rimMinX = rowMinX[ry]
                if (rowMaxX[ry] > rimMaxX) rimMaxX = rowMaxX[ry]
            }
        }
        val midX = (rimMinX + rimMaxX) / 2f
        val leftCut = rimMinX + (rimMaxX - rimMinX) * 0.35f
        val rightCut = rimMinX + (rimMaxX - rimMinX) * 0.65f

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
                rimSumX += px
                rimSumY += py
                rimCount++
                if (px <= leftCut) {
                    leftSumY += py
                    leftCount++
                } else if (px >= rightCut) {
                    rightSumY += py
                    rightCount++
                }
            }
        }

        if (rimCount < 12) return null
        val cx = (rimSumX.toFloat() / rimCount.toFloat()) / gw.toFloat()
        val cy = (rimSumY.toFloat() / rimCount.toFloat()) / gh.toFloat()

        val angleDeg = if (leftCount >= 3 && rightCount >= 3 && abs(rightCut - leftCut) > 4f) {
            val dy = (rightSumY.toFloat() / rightCount) - (leftSumY.toFloat() / leftCount)
            val dx = (rightCut - leftCut) * 0.7f
            (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat().coerceIn(-35f, 35f)
        } else {
            0f
        }

        // Prefer wide oval rims matching Dunk Shot hoop width (~16%-24% of screen width)
        val widthNorm = (rimMaxX - rimMinX + 1).toFloat() / gw.toFloat()
        val widthScore = 1f - abs(widthNorm - 0.19f).coerceAtMost(0.18f) * 3f
        return RimCandidate(
            normX = cx.coerceIn(0.05f, 0.95f),
            normY = cy.coerceIn(0.10f, 0.88f),
            angleDeg = angleDeg,
            score = widthScore + (rimCount.coerceAtMost(120) / 120f) * 0.5f
        )
    }

    private fun countSurroundingRimSupport(
        cx: Int,
        cy: Int,
        radius: Int,
        gw: Int,
        gh: Int,
        grayMask: BooleanArray,
        rimMask: BooleanArray
    ): Int {
        val x0 = (cx - radius).coerceAtLeast(0)
        val x1 = (cx + radius).coerceAtMost(gw - 1)
        val y0 = (cy - radius).coerceAtLeast(0)
        val y1 = (cy + radius).coerceAtMost(gh - 1)
        var hits = 0
        for (y in y0..y1 step 2) {
            val row = y * gw
            for (x in x0..x1 step 2) {
                if (grayMask[row + x] || rimMask[row + x]) hits++
            }
        }
        return hits
    }

    private fun extractComponents(
        mask: BooleanArray,
        gw: Int,
        gh: Int,
        yStart: Int,
        yEnd: Int,
        xStart: Int,
        xEnd: Int,
        minCount: Int
    ): List<Component> {
        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        val results = ArrayList<Component>()
        val tempPixels = IntArray(gw * gh)

        for (y in yStart until yEnd) {
            val rowOffset = y * gw
            for (x in xStart until xEnd) {
                val startIdx = rowOffset + x
                if (!mask[startIdx] || visited[startIdx]) continue

                var head = 0
                var tail = 0
                queue[tail++] = startIdx
                visited[startIdx] = true

                var count = 0
                var minX = x
                var maxX = x
                var minY = y
                var maxY = y
                var sumX = 0L
                var sumY = 0L

                while (head < tail) {
                    val curr = queue[head++]
                    val cx = curr % gw
                    val cy = curr / gw

                    tempPixels[count++] = curr
                    if (cx < minX) minX = cx
                    if (cx > maxX) maxX = cx
                    if (cy < minY) minY = cy
                    if (cy > maxY) maxY = cy
                    sumX += cx
                    sumY += cy

                    for (dy in -1..1) {
                        val ny = cy + dy
                        if (ny < yStart || ny >= yEnd) continue
                        val nRow = ny * gw
                        for (dx in -1..1) {
                            if (dx == 0 && dy == 0) continue
                            val nx = cx + dx
                            if (nx < xStart || nx >= xEnd) continue
                            val nIdx = nRow + nx
                            if (mask[nIdx] && !visited[nIdx]) {
                                visited[nIdx] = true
                                queue[tail++] = nIdx
                            }
                        }
                    }
                }

                if (count >= minCount) {
                    results.add(
                        Component(
                            count = count,
                            minX = minX,
                            maxX = maxX,
                            minY = minY,
                            maxY = maxY,
                            sumX = sumX,
                            sumY = sumY,
                            pixels = tempPixels.copyOf(count)
                        )
                    )
                }
            }
        }
        return results
    }
}
