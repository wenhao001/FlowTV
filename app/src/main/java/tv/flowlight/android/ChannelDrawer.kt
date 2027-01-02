package tv.flowlight.android

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** A separate focus surface over the player. Moving focus never changes the stream. */
internal class ChannelDrawer(context: Context, private val docked: Boolean = false, private val closed: () -> Unit) : LinearLayout(context) {
    private val mint = TvStyle.accent
    private val ink = TvStyle.canvas
    private val selected = intArrayOf(android.R.attr.state_activated)
    private var bindLogo: ((StationLogo,Int)->Unit)?=null
    private var detail: ((Int) -> String?)? = null
    fun refreshDates() { if (detail != null) rows.invalidateViews() }
    private var channels = emptyList<String>()
    private var action: ((Int) -> Unit)? = null
    private val footer = label(13, TvStyle.secondary)
    private val sub = label(12, mint)
    private var waiting = false
    private var onFocusRow: ((Int) -> Unit)? = null
    fun focusList() { rows.requestFocus() }
    fun path(text: String) { sub.text = text }
    private var playing = -1
    private val heading = label(18, Color.WHITE)
    private val count = label(12, mint)
    private val rows = ListView(context)
    private var leaving = false
    private val autoHide = Runnable {
        leaving = true
        animate().translationX(-width.toFloat()).setDuration(175L)
            .setInterpolator(tvEase).withEndAction { hide() }.start()
    }

    private fun cancelDismissal() {
        removeCallbacks(autoHide)
        if (leaving) {
            leaving = false
            animate().cancel()
            translationX = 0f
        }
    }

    fun resetIdleTimer() {
        cancelDismissal()
        if (!docked && !waiting && visibility == VISIBLE) postDelayed(autoHide, 5_000L)
    }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun label(size: Int, tint: Int) = TextView(context).apply {
        tvType(size)
        setTextColor(tint)
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }
    private fun colors(default: Int) = ColorStateList(
        arrayOf(selected, intArrayOf()), intArrayOf(ink, default)
    )

    init {
        visibility = GONE
        orientation = VERTICAL
        if(docked) {
            setPadding(dp(6),0,dp(10),0)
            heading.setPadding(dp(5),0,0,0)
            heading.tvType(16)
            count.setPadding(0,0,dp(8),0)
            count.setTextColor(TvStyle.secondary)
            footer.gravity=Gravity.CENTER
            background=glass(0x14ffffff,26,0x2cffffff)
        } else {
            setPadding(dp(15),dp(12),dp(11),dp(8))
            sub.ellipsize=TextUtils.TruncateAt.START
            setBackgroundColor(Color.argb(237,8,21,37))
            elevation=dp(6).toFloat()
            addView(sub,LayoutParams(-1,dp(20)))
        }
        val header=LinearLayout(context)
        header.addView(heading,LayoutParams(0,-1,1f))
        header.addView(count,LayoutParams(-2,-1))
        addView(header,LayoutParams(-1,dp(if(docked) 46 else 36)))
        rows.selector = ColorDrawable(Color.TRANSPARENT)
        rows.viewTreeObserver.addOnPreDrawListener {
            if(rows.isShown) {
                val active=if(rows.hasFocus()) rows.selectedItemPosition-rows.firstVisiblePosition else -1
                for(i in 0 until rows.childCount) {
                    val row=rows.getChildAt(i) as LinearLayout
                    if(row.isActivated!=(i==active)){
                        row.isActivated=i==active
                        row.getChildAt(0).isActivated=row.isActivated
                        row.getChildAt(2).isActivated=row.isActivated
                    }
                }
            }
            true
        }
        rows.divider = null
        rows.dividerHeight = dp(if(docked) 4 else 3)
        rows.isVerticalScrollBarEnabled = false
        rows.adapter = object : BaseAdapter() {
            override fun getCount() = channels.size
            override fun getItem(i: Int) = channels[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val row = old as? LinearLayout ?: makeRow()
                (row.getChildAt(0) as TextView).apply {
                    visibility=if(docked && i!=playing) GONE else VISIBLE
                    text = if (i == playing) "▶" else if (docked) "" else (i + 1).toString()
                    setTextColor(colors(if (i == playing) mint else TvStyle.secondary))
                }
                val badge=row.getChildAt(1) as StationLogo
                badge.visibility=if(bindLogo==null) GONE else VISIBLE
                bindLogo?.invoke(badge,i)
                (row.getChildAt(2) as TextView).apply {
                    val extra = detail?.invoke(i)
                    row.layoutParams.height = dp(if(extra!=null) 48 else if(docked) 39 else 37)
                    if (extra != null) sourceLine(channels[i],extra,parent.width-dp(61))
                    else {
                        isSingleLine = true
                        ellipsize = TextUtils.TruncateAt.MARQUEE
                        text = channels[i]
                    }
                    setTextColor(colors(if(docked) TvStyle.secondary else Color.WHITE))
                }
                return row
            }
        }
        rows.setOnItemClickListener { _, _, i, _ -> choose(i) }
        rows.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            override fun onItemSelected(parent: AdapterView<*>?, child: View?, i: Int, id: Long) {
                count.text = "  " + (i + 1) + " / " + channels.size
                if (i in channels.indices) onFocusRow?.invoke(i)
            }
        }
        addView(rows, LayoutParams(-1, 0, 1f))
        addView(footer, LayoutParams(-1, dp(30)))
    }

    private fun makeRow() = LinearLayout(context).apply {
        layoutParams = AbsListView.LayoutParams(-1, dp(36))
        setPadding(dp(if(docked) 12 else 9), 0, dp(8), 0)
        background = StateListDrawable().apply {
            addState(selected, GradientDrawable().apply {
                cornerRadius = dp(if(docked) 10 else 8).toFloat()
                setColor(mint)

            })
            addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
        }
        addView(label(12, mint), LayoutParams(dp(if (docked) 13 else 38), -1))
        addView(StationLogo(context),LayoutParams(dp(32),dp(25)).apply {gravity=Gravity.CENTER_VERTICAL;rightMargin=dp(7)})
        addView(label(16, Color.WHITE).apply {
            ellipsize = TextUtils.TruncateAt.MARQUEE
            marqueeRepeatLimit = -1
        }, LayoutParams(0, -1, 1f))
    }

    fun show(labels: List<String>, name: String, path: String, help: String,
             marked: Int = -1, focus: Int = marked, loading: Boolean = false, onFocus: ((Int) -> Unit)? = null, subtitle: ((Int) -> String?)? = null, logo: ((StationLogo,Int)->Unit)? = null, select: (Int) -> Unit) {
        if (labels.isEmpty()) return
        bindLogo = logo
        detail = subtitle
        channels = labels
        action = select
        onFocusRow = onFocus
        waiting = loading
        playing = marked
        val pos = focus.coerceIn(0, labels.lastIndex)
        heading.text = name
        sub.text = path
        footer.text = help
        footer.visibility=if(help.startsWith("←"))View.GONE else View.VISIBLE
        count.text = "  " + (pos + 1) + " / " + labels.size
        (rows.adapter as BaseAdapter).notifyDataSetChanged()
        if (visibility != VISIBLE) {
            visibility = VISIBLE
            if (!docked) translationX = -resources.displayMetrics.widthPixels * .28f
            if (!docked) animate().translationX(0f).setDuration(205L).setInterpolator(tvEase).start()
        }
        if (!docked) rows.requestFocus()
        rows.setSelectionFromTop(pos, minOf(pos, 4) * dp(if(docked) 47 else 40))
        resetIdleTimer()
    }
    val focusIndex get() = rows.selectedItemPosition
    fun confirm() = choose(rows.selectedItemPosition)
    private fun choose(i: Int) {
        if (i in channels.indices) action?.invoke(i)
    }
    fun hide() {
        if (visibility == INVISIBLE) visibility = GONE
        if (visibility != VISIBLE) return
        closed()
        action = null
        bindLogo = null
        detail = null
        onFocusRow = null
        cancelDismissal()
        animate().cancel()
        visibility = GONE
        channels = emptyList()
        (rows.adapter as BaseAdapter).notifyDataSetChanged()
    }
}
