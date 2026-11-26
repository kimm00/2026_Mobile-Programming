package com.example.focustrace.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.text.TextPaint
import androidx.core.content.ContextCompat
import com.example.focustrace.R
import java.io.File

fun stampAndNormalizePhotoFile(context: Context, file: File, stampText: String) {
    try {
        val rotation = getExifRotation(file)
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return
        val rotated = if (rotation != 0f) {
            val matrix = Matrix().apply { postRotate(rotation) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true).also {
                if (it != bitmap) bitmap.recycle()
            }
        } else {
            bitmap
        }

        val stamped = stampBitmap(context, rotated, stampText)
        if (stamped != rotated) rotated.recycle()

        file.outputStream().use { out ->
            stamped.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        stamped.recycle()

        val exifInterface = ExifInterface(file.absolutePath)
        exifInterface.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString())
        exifInterface.saveAttributes()
    } catch (_: Exception) {
    }
}

private fun getExifRotation(file: File): Float {
    try {
        val exifInterface = ExifInterface(file.absolutePath)
        val orientation = exifInterface.getAttributeInt(
            ExifInterface.TAG_ORIENTATION,
            ExifInterface.ORIENTATION_NORMAL
        )
        return when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (_: Exception) {
        return 0f
    }
}

private fun stampBitmap(context: Context, bitmap: Bitmap, stampText: String): Bitmap {
    val mutableBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
    val canvas = android.graphics.Canvas(mutableBitmap)

    val paint = android.graphics.Paint().apply {
        isAntiAlias = true
    }

    val textPaint = TextPaint().apply {
        isAntiAlias = true
        color = Color.WHITE
        textSize = (bitmap.width.toFloat() / 45f).coerceIn(24f, 54f)
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }

    val textWidth = textPaint.measureText(stampText)
    val fontMetrics = textPaint.fontMetrics
    val textHeight = fontMetrics.descent - fontMetrics.ascent

    val paddingH = textHeight * 0.8f
    val paddingV = textHeight * 0.5f
    val iconSize = textHeight

    val totalWidth = iconSize + paddingH + textWidth + paddingH * 2
    val totalHeight = textHeight + paddingV * 2

    val left = (bitmap.width - totalWidth) / 2f
    val top = (bitmap.height - totalHeight) / 2f
    val right = left + totalWidth
    val bottom = top + totalHeight

    paint.color = Color.parseColor("#80000000")
    val cornerRadius = totalHeight / 2f
    canvas.drawRoundRect(left, top, right, bottom, cornerRadius, cornerRadius, paint)

    val iconLeft = left + paddingH
    val iconTop = top + (totalHeight - iconSize) / 2f
    val iconDrawable = ContextCompat.getDrawable(context, R.drawable.ic_trace_calm_stone)
    if (iconDrawable != null) {
        iconDrawable.setBounds(iconLeft.toInt(), iconTop.toInt(), (iconLeft + iconSize).toInt(), (iconTop + iconSize).toInt())
        iconDrawable.draw(canvas)
    }

    val textX = iconLeft + iconSize + paddingH
    val textY = top + paddingV - fontMetrics.ascent
    canvas.drawText(stampText, textX, textY, textPaint)

    return mutableBitmap
}
