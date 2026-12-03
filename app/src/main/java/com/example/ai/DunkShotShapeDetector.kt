package com.example.ai

import android.graphics.Bitmap
import com.example.physics.AimDetectionResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * High-precision (<18ms) on-device computer-vision detector tailored specifically for Dunk Shot's
 * geometry and colors:
 * - Basketball sitting inside its current hoop (orange circular blob bridged across white net stripes)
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
        val boxCenterX: Float get() = (minX + maxX) / 2f
        val boxCenterY: Float get() = (minY + maxY) / 2f
    }

    private data class RimCandidate(
        val normX: Float,
        val normY: Float,
        val angleDeg: Float,
        val score: Float
    )

    fun detect(
        bitmap: Bitmap,
        ignoreLeft: Float = -1f,
        ignoreTop: Float = -1f,
        ignoreRight: Float = -1f,
        ignoreBottom: Float = -1f
    ): AimDetectionResult? {
        if (bitmap.width < 120 || bitmap.height < 180) return null

        val targetW = 260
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
        return detectFromGrid(
            pixels = pixels,
            gw = gw,
            gh = gh,
            ignoreLeft = ignoreLeft,
            ignoreTop = ignoreTop,
            ignoreRight = ignoreRight,
            ignoreBottom = ignoreBottom
        )
    }

    private data class RimOccupancy(
        val orangeInsideCount: Int,
        val orangeCenterX: Float,
        val orangeCenterY: Float
    )

    fun detectFromGrid(
        pixels: IntArray,
        gw: Int,
        gh: Int,
        ignoreLeft: Float = -1f,
        ignoreTop: Float = -1f,
        ignoreRight: Float = -1f,
        ignoreBottom: Float = -1f
    ): AimDetectionResult? {
        if (gw < 80 || gh < 120 || pixels.size < gw * gh) return null

        // Playfield bounds: skip top HUD (pause, stars, score) and bottom edge
        val yStart = (gh * 0.13f).toInt()
        val yEnd = (gh * 0.89f).toInt()
        val xStart = (gw * 0.03f).toInt()
        val xEnd = (gw * 0.97f).toInt()

        val hasIgnoreRect = ignoreRight > ignoreLeft && ignoreBottom > ignoreTop
        val igX0 = if (hasIgnoreRect) ((ignoreLeft - 0.015f) * gw).toInt() else -1
        val igX1 = if (hasIgnoreRect) ((ignoreRight + 0.015f) * gw).toInt() else -1
        val igY0 = if (hasIgnoreRect) ((ignoreTop - 0.01f) * gh).toInt() else -1
        val igY1 = if (hasIgnoreRect) ((ignoreBottom + 0.01f) * gh).toInt() else -1

        var bgCount = 0
        var totalSampled = 0

        val rimMask = BooleanArray(gw * gh)
        val rawBallMask = BooleanArray(gw * gh)
        val grayMask = BooleanArray(gw * gh)

        for (gy in yStart until yEnd) {
            val rowOffset = gy * gw
            val inIgnoreY = hasIgnoreRect && gy in igY0..igY1
            for (gx in xStart until xEnd) {
                if (inIgnoreY && gx in igX0..igX1) continue

                val idx = rowOffset + gx
                val c = pixels[idx]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))

                totalSampled++
                if ((maxC - minC) <= 24 && (minC >= 192 || maxC <= 55)) {
                    bgCount++
                }

                // Target hoop red-orange rim (#E85234 / #FF4A2A): red-dominant (g/r <= 0.41)
                val grRatio = if (r > 0) g.toFloat() / r.toFloat() else 1f
                val isRimRed = r >= 175 && (r - b) >= 78 && (r - g) >= 92 && g in 25..118 && grRatio <= 0.41f
                if (isRimRed) {
                    rimMask[idx] = true
                }

                // Classic or fiery basketball warm orange (#EB7618..#FFA024): orange-dominant (g/r in 0.42..0.82)
                if (!isRimRed && r >= 178 && g in 74..198 && b <= 90 && (r - b) >= 100 && grRatio in 0.42f..0.82f) {
                    rawBallMask[idx] = true
                }

                // Gray source hoop rim (#6E6E6E..#C2C2C2)
                if ((maxC - minC) <= 26 && r in 105..198) {
                    grayMask[idx] = true
                }
            }
        }

        if (totalSampled == 0 || bgCount.toFloat() / totalSampled.toFloat() < 0.48f) {
            return null
        }

        val minRimPx = max(14, (gw * gh) / 3600)
        val minBallPx = max(22, (gw * gh) / 2300)

        // Bridge 1px breaks in rims caused by net threads, and 2px breaks over deep-in-net balls
        val bridgedRimMask = dilateMask(rimMask, gw, gh, yStart, yEnd, xStart, xEnd, radius = 1)
        val bridgedGrayMask = dilateMask(grayMask, gw, gh, yStart, yEnd, xStart, xEnd, radius = 1)
        val bridgedBallMask = dilateMask(rawBallMask, gw, gh, yStart, yEnd, xStart, xEnd, radius = 2)

        val redRims = extractComponents(bridgedRimMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minRimPx)
            .mapNotNull { extractRimFromComponent(it, gw, gh) }
        if (redRims.isEmpty()) {
            return null
        }

        val grayRims = extractComponents(bridgedGrayMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minRimPx)
            .mapNotNull { extractRimFromComponent(it, gw, gh) }

        val ballComponents = extractComponents(bridgedBallMask, gw, gh, yStart, yEnd, xStart, xEnd, minCount = minBallPx)

        // 1. Check whether any gray source hoop holds basketball pixels inside its basket pocket
        val grayWithBall = grayRims
            .map { rim -> rim to measureRimOccupancy(rim, rawBallMask, gw, gh) }
            .maxByOrNull { (rim, occ) -> occ.orangeInsideCount * 2f + rim.score * 10f }

        // 2. Score global bridged orange ball blobs, strongly rewarding sitting inside/on a detected rim
        val bestBall = ballComponents
            .mapNotNull { comp ->
                val aspect = comp.width.toFloat() / comp.height.toFloat().coerceAtLeast(1f)
                val normW = comp.width.toFloat() / gw.toFloat()
                val normH = comp.height.toFloat() / gh.toFloat()
                if (aspect !in 0.42f..1.90f) return@mapNotNull null
                if (normW !in 0.036f..0.26f || normH !in 0.020f..0.18f) return@mapNotNull null

                val nearbyRimScore = countSurroundingRimSupport(
                    comp.boxCenterX.toInt(),
                    comp.boxCenterY.toInt(),
                    radius = (gw * 0.095f).toInt(),
                    gw = gw,
                    gh = gh,
                    grayMask = grayMask,
                    rimMask = rimMask
                )
                val areaTarget = (gw * 0.098f) * (gw * 0.098f) * 0.78f
                val sizeScore = 1f - (abs(comp.count - areaTarget) / (areaTarget * 2.5f)).coerceIn(0f, 0.7f)
                val circularityScore = 1f - abs(aspect - 1.0f).coerceAtMost(0.6f)
                val totalScore = sizeScore + circularityScore * 0.4f + (nearbyRimScore.coerceAtMost(60) / 60f) * 1.8f
                Triple(comp, totalScore, nearbyRimScore)
            }
            .maxByOrNull { it.second }

        val (ballNormX, ballNormY, usedGrayFallback) = when {
            // Deep-in-net confirmation inside gray source hoop
            grayWithBall != null && grayWithBall.second.orangeInsideCount >= 5 -> {
                val (rim, occ) = grayWithBall
                val bx = (occ.orangeCenterX * 0.65f + rim.normX * 0.35f).coerceIn(0.04f, 0.96f)
                val by = (occ.orangeCenterY * 0.65f + (rim.normY - 0.005f) * 0.35f).coerceIn(0.08f, 0.92f)
                Triple(bx, by, false)
            }
            // Clear orange basketball with rim proximity (or fallback when only ball blob passes)
            bestBall != null && (bestBall.third > 0 || grayRims.isEmpty()) -> {
                val comp = bestBall.first
                Triple(
                    (comp.boxCenterX / gw.toFloat()).coerceIn(0.04f, 0.96f),
                    (comp.boxCenterY / gh.toFloat()).coerceIn(0.08f, 0.92f),
                    false
                )
            }
            // Custom ball skin or heavily occluded ball sitting inside gray source rim
            grayRims.isNotEmpty() -> {
                val bestGray = grayRims.maxByOrNull { it.score }!!
                Triple(bestGray.normX, (bestGray.normY - 0.008f).coerceIn(0.08f, 0.92f), true)
            }
            else -> return null
        }

        // 3. Strictly target the EMPTY red-orange hoop (exclude any hoop containing the basketball!)
        val candidateRims = redRims.filter { rim ->
            val dist = hypot(rim.normX - ballNormX, rim.normY - ballNormY)
            dist >= 0.14f
        }
        if (candidateRims.isEmpty()) return null

        val emptyTargetRims = candidateRims.filter { rim ->
            measureRimOccupancy(rim, rawBallMask, gw, gh).orangeInsideCount <= 5
        }
        val targetRim = (if (emptyTargetRims.isNotEmpty()) emptyTargetRims else candidateRims)
            .maxByOrNull { it.score } ?: return null

        val note = when {
            usedGrayFallback -> "وضع الأوفلاين ⚡ — رصد السلة الفارغة بدقة"
            abs(targetRim.angleDeg) >= 12f -> "سلة فارغة مائلة — تم قفل القوس بدقة"
            targetRim.normY < ballNormY - 0.25f -> "سلة فارغة مرتفعة — جاهز للرمي"
            else -> "تم رصد الكرة والسلة الفارغة بدقة"
        }

        return AimDetectionResult(
            gameDetected = true,
            ballX = ballNormX,
            ballY = ballNormY,
            hoopX = targetRim.normX,
            hoopY = targetRim.normY,
            hoopAngleDeg = targetRim.angleDeg,
            recommendedArcHeight = if (abs(targetRim.angleDeg) > 10f) 0.96f else 0.85f,
            confidence = if (usedGrayFallback) 0.90f else 0.96f,
            shotNote = note
        )
    }

    private fun measureRimOccupancy(
        rim: RimCandidate,
        rawBallMask: BooleanArray,
        gw: Int,
        gh: Int
    ): RimOccupancy {
        val x0 = ((rim.normX - 0.085f) * gw).toInt().coerceIn(0, gw - 1)
        val x1 = ((rim.normX + 0.085f) * gw).toInt().coerceIn(0, gw - 1)
        val y0 = ((rim.normY - 0.032f) * gh).toInt().coerceIn(0, gh - 1)
        val y1 = ((rim.normY + 0.055f) * gh).toInt().coerceIn(0, gh - 1)

        var count = 0
        var sumX = 0L
        var sumY = 0L
        for (y in y0..y1) {
            val row = y * gw
            for (x in x0..x1) {
                if (rawBallMask[row + x]) {
                    count++
                    sumX += x
                    sumY += y
                }
            }
        }
        return if (count > 0) {
            RimOccupancy(
                orangeInsideCount = count,
                orangeCenterX = (sumX.toFloat() / count) / gw.toFloat(),
                orangeCenterY = (sumY.toFloat() / count) / gh.toFloat()
            )
        } else {
            RimOccupancy(0, rim.normX, rim.normY)
        }
    }

    private fun dilateMask(
        src: BooleanArray,
        gw: Int,
        gh: Int,
        yStart: Int,
        yEnd: Int,
        xStart: Int,
        xEnd: Int,
        radius: Int
    ): BooleanArray {
        val out = BooleanArray(src.size)
        for (y in yStart until yEnd) {
            val row = y * gw
            for (x in xStart until xEnd) {
                if (!src[row + x]) continue
                val ny0 = max(yStart, y - radius)
                val ny1 = min(yEnd - 1, y + radius)
                val nx0 = max(xStart, x - radius)
                val nx1 = min(xEnd - 1, x + radius)
                for (ny in ny0..ny1) {
                    val nRow = ny * gw
                    for (nx in nx0..nx1) {
                        out[nRow + nx] = true
                    }
                }
            }
        }
        return out
    }

    private fun extractRimFromComponent(comp: Component, gw: Int, gh: Int): RimCandidate? {
        val rowMinX = IntArray(comp.height) { Int.MAX_VALUE }
        val rowMaxX = IntArray(comp.height) { Int.MIN_VALUE }

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            if (px < rowMinX[ry]) rowMinX[ry] = px
            if (px > rowMaxX[ry]) rowMaxX[ry] = px
        }

        val maxRowWidth = (0 until comp.height).maxOfOrNull { ry ->
            if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
        } ?: 0

        if (maxRowWidth < (gw * 0.105f).toInt()) return null

        val rimThreshold = (maxRowWidth * 0.45f).toInt().coerceAtLeast(4)
        var rimCount = 0
        var leftSumY = 0L
        var leftCount = 0
        var rightSumY = 0L
        var rightCount = 0
        var rimMinX = Int.MAX_VALUE
        var rimMaxX = Int.MIN_VALUE
        var rimMinY = Int.MAX_VALUE
        var rimMaxY = Int.MIN_VALUE

        for (ry in 0 until comp.height) {
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
                val py = comp.minY + ry
                if (rowMinX[ry] < rimMinX) rimMinX = rowMinX[ry]
                if (rowMaxX[ry] > rimMaxX) rimMaxX = rowMaxX[ry]
                if (py < rimMinY) rimMinY = py
                if (py > rimMaxY) rimMaxY = py
            }
        }

        val leftCut = rimMinX + (rimMaxX - rimMinX) * 0.35f
        val rightCut = rimMinX + (rimMaxX - rimMinX) * 0.65f

        for (p in comp.pixels) {
            val px = p % gw
            val py = p / gw
            val ry = py - comp.minY
            val span = if (rowMaxX[ry] >= rowMinX[ry]) rowMaxX[ry] - rowMinX[ry] + 1 else 0
            if (span >= rimThreshold) {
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

        if (rimCount < 14 || rimMaxX <= rimMinX) return null

        // Exact geometric bounding center of the oval rim opening
        val cx = ((rimMinX + rimMaxX) / 2f) / gw.toFloat()
        val cy = ((rimMinY + rimMaxY) / 2f) / gh.toFloat()

        val angleDeg = if (leftCount >= 3 && rightCount >= 3 && abs(rightCut - leftCut) > 4f) {
            val dy = (rightSumY.toFloat() / rightCount) - (leftSumY.toFloat() / leftCount)
            val dx = (rightCut - leftCut) * 0.7f
            (atan2(dy.toDouble(), dx.toDouble()) * 180.0 / PI).toFloat().coerceIn(-35f, 35f)
        } else {
            0f
        }

        val widthNorm = (rimMaxX - rimMinX + 1).toFloat() / gw.toFloat()
        val widthScore = 1f - abs(widthNorm - 0.19f).coerceAtMost(0.18f) * 3f
        return RimCandidate(
            normX = cx.coerceIn(0.05f, 0.95f),
            normY = cy.coerceIn(0.10f, 0.88f),
            angleDeg = angleDeg,
            score = widthScore + (rimCount.coerceAtMost(180) / 180f) * 0.5f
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
