package com.example.focustrace.ui.report

import android.content.Context
import android.widget.TextView
import com.example.focustrace.R
import com.github.mikephil.charting.components.MarkerView
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.highlight.Highlight
import com.github.mikephil.charting.utils.MPPointF

/**
 * Custom MarkerView for MPAndroidChart displaying interactive date range and focus duration tooltips.
 */
class FocusMarkerView : MarkerView {
    private var contentProvider: ((Float) -> Pair<String, String>)? = null

    private val tvTooltipDate: TextView? = findViewById(R.id.tvTooltipDate)
    private val tvTooltipDuration: TextView? = findViewById(R.id.tvTooltipDuration)

    constructor(context: Context, layoutResource: Int) : super(context, layoutResource)

    constructor(context: Context, layoutResource: Int, contentProvider: (Float) -> Pair<String, String>) : super(context, layoutResource) {
        this.contentProvider = contentProvider
    }

    override fun refreshContent(e: Entry?, highlight: Highlight?) {
        if (e != null && contentProvider != null) {
            val (dateText, durationText) = contentProvider!!(e.x)
            tvTooltipDate?.text = dateText
            tvTooltipDuration?.text = durationText
        }
        super.refreshContent(e, highlight)
    }

    override fun getOffset(): MPPointF {
        return MPPointF((-(width / 2)).toFloat(), (-height - 15).toFloat())
    }
}
