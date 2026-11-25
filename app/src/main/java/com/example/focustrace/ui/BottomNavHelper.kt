package com.example.focustrace.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.focustrace.MainActivity
import com.example.focustrace.R
import com.example.focustrace.databinding.LayoutBottomNavBinding

object BottomNavHelper {

    enum class Tab {
        HOME, REPORT, JOURNAL
    }

    fun setup(activity: Activity, nav: LayoutBottomNavBinding, current: Tab) {
        val darkColor = ContextCompat.getColor(activity, R.color.focus_text_dark)
        val secondaryColor = ContextCompat.getColor(activity, R.color.focus_text_secondary)

        fun bindTab(
            tab: Tab,
            btn: android.view.View,
            iv: android.widget.ImageView,
            tv: android.widget.TextView
        ) {
            val isCurrent = (tab == current)
            if (isCurrent) {
                iv.imageTintList = android.content.res.ColorStateList.valueOf(darkColor)
                tv.setTextColor(darkColor)
                tv.setTypeface(null, Typeface.BOLD)
            } else {
                iv.imageTintList = android.content.res.ColorStateList.valueOf(secondaryColor)
                tv.setTextColor(secondaryColor)
                tv.setTypeface(null, Typeface.NORMAL)
            }

            btn.setOnClickListener {
                if (isCurrent) return@setOnClickListener

                when (tab) {
                    Tab.HOME -> {
                        val intent = Intent(activity, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        }
                        activity.startActivity(intent)
                    }
                    Tab.REPORT -> {
                        val intent = Intent(activity, ReportActivity::class.java)
                        activity.startActivity(intent)
                    }
                    Tab.JOURNAL -> {
                        val intent = Intent(activity, JournalActivity::class.java)
                        activity.startActivity(intent)
                    }
                }

                if (current != Tab.HOME) {
                    activity.finish()
                }
            }
        }

        bindTab(Tab.HOME, nav.btnNavHome, nav.ivNavHome, nav.tvNavHome)
        bindTab(Tab.REPORT, nav.btnNavReport, nav.ivNavReport, nav.tvNavReport)
        bindTab(Tab.JOURNAL, nav.btnNavJournal, nav.ivNavJournal, nav.tvNavJournal)

        ViewCompat.setOnApplyWindowInsetsListener(nav.root) { v, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val inset = systemBars.bottom
            v.setPadding(v.paddingLeft, v.paddingTop, v.paddingRight, inset)
            val baseHeight = (64 * activity.resources.displayMetrics.density).toInt()
            v.layoutParams.height = baseHeight + inset
            v.requestLayout()
            insets
        }
    }
}
