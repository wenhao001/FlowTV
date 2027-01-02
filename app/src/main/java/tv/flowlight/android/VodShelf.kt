package tv.flowlight.android

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.*
import android.widget.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Future

internal class VodShelf(context:Context, private val io:ExecutorService,
    private val launch:(Entry)->Unit, private val favorite:(Entry)->Unit,
    private val resume:(Entry)->Long, private val categories:()->Unit,
    private val completed:(Entry)->Boolean, private val playing:()->String?,
    private val starred:(Entry)->Boolean, private val detailLayout:()->Unit) : LinearLayout(context) {
    private val images = PosterLoader()
    // Keep credentials and stream URLs in memory only. Source identity also
    // invalidates a cached listing when an account is edited.
    private data class Key(val source:Source, val series:Boolean, val id:String?)
    private class Cached(val entries:List<Entry>,val at:Long=android.os.SystemClock.elapsedRealtime())
    private val cache = object:android.util.LruCache<Key,Cached>(12000) {
        override fun sizeOf(key:Key,value:Cached) = value.entries.size.coerceAtLeast(200)
    }
    private fun cached(key:Key) = cache.get(key)?.takeIf {
        android.os.SystemClock.elapsedRealtime()-it.at < 300000L
    }?.entries
    fun groups(source:Source,series:Boolean) = cached(Key(source,series,null))
    fun remember(source:Source,series:Boolean,groups:List<Entry>) {
        if(groups.size>1) cache.put(Key(source,series,null),Cached(groups))
    }
    fun refresh(source:Source,series:Boolean) {
        cache.snapshot().keys.filter { it.source===source && it.series==series }.forEach { cache.remove(it) }
    }
    private val mint = TvStyle.accent
    private val muted = TvStyle.secondary
    private val panel = TvStyle.surface
    private var src:Source? = null
    private var category:Entry? = null
    private var series = false
    val filters=FrameLayout(context)
    fun filterSaved(items:List<Entry>){
        val urls=items.map{it.url}.toSet()
        val posters=items.map{it.poster}.filter{it.isNotBlank()}.toSet()
        val matches=titles.filter{e->e.url in urls || e.poster in posters || e.versions.any{it.url in urls}}
        if(matches.isEmpty()){android.widget.Toast.makeText(context,"当前列表暂无匹配内容",0).show();return}
        category=Entry("筛选",meta="filtered");titles=matches;jump(0);(grid.adapter as? BaseAdapter)?.notifyDataSetChanged();enter()
    }
    fun sortTitles(){
        if(titles.isEmpty())return
        titles=titles.sortedBy{it.title};jump(0);(grid.adapter as? BaseAdapter)?.notifyDataSetChanged();enter()
    }
    private var titles = emptyList<Entry>()
    fun suggestions(source:Source,shows:Boolean):List<String> =
        if(src?.key==source.key && series==shows) titles.take(4).map{it.title} else emptyList()
    private var detail:Entry? = null
    private var seasons = emptyList<List<Entry>>()
    private var season = 0
    private var pos = 0
    private var offset = 0
    private val columns = 7
    private val capacity = columns * 2
    var pageInfo:(String)->Unit = {}
    lateinit var backdrop:Backdrop
    private fun report() {
        if(titles.isEmpty() || detail!=null) return
        pageInfo("${pos/columns+1} / ${(titles.size+columns-1)/columns} 行    ·    ${titles.size} 部   │   ${category?.title.orEmpty()}")
    }
    private fun jump(index:Int) {
        if(titles.isEmpty())return
        val target=index.coerceIn(titles.indices)
        val rowStart=target/columns*columns
        // Keep the overlapping row visible when crossing either edge.
        val base=when {
            target<offset -> rowStart
            target>=offset+capacity -> rowStart-columns
            else -> offset
        }
        pos=target

        if(offset!=base) {
            offset=base
            (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
        }
        grid.setSelection(target-offset)
        grid.invalidate()
        grid.post {showPosition()}
        report()
    }
    private var pressedTitle:Entry?=null
    fun confirm(event:KeyEvent):Boolean {
        if(event.keyCode!=KeyEvent.KEYCODE_DPAD_CENTER && event.keyCode!=KeyEvent.KEYCODE_ENTER &&
            event.keyCode!=KeyEvent.KEYCODE_NUMPAD_ENTER) return false
        if(event.action==KeyEvent.ACTION_UP) {
            val item=pressedTitle ?: return false
            pressedTitle=null
            if(!event.isCanceled && grid.hasFocus() && detail==null && titles.getOrNull(pos)===item) {
                if(!series && item.versions.isEmpty() && event.eventTime-event.downTime>=android.view.ViewConfiguration.getLongPressTimeout())
                    favorite(item)
                else viewTitle(pos)
            }
            return true
        }
        if(!grid.hasFocus() || detail!=null || pos !in titles.indices) return false
        if(event.repeatCount==0) pressedTitle=titles[pos]
        return true
    }
    fun searchRowEnd():Boolean = grid.hasFocus() && detail==null && category?.meta?.startsWith("search:")==true &&
        pos in titles.indices && (pos==titles.lastIndex || (pos+1)%grid.numColumns.coerceAtLeast(1)==0)
    fun navigate(key:Int):Boolean {
        if(detail!=null && controls.hasFocus() && key==KeyEvent.KEYCODE_DPAD_DOWN)return body.requestFocus()
        if(detail!=null && body.hasFocus() && key==KeyEvent.KEYCODE_DPAD_UP)return controls.getChildAt(0).requestFocus()
        if(detail!=null && versionButton.isShown) {
            if(key==KeyEvent.KEYCODE_DPAD_UP && body.hasFocus() && (body.selectedItemPosition<body.numColumns))
                return versionButton.requestFocus()
            if(key==KeyEvent.KEYCODE_DPAD_DOWN && versionButton.hasFocus())return body.requestFocus()
            if(versionButton.hasFocus() && (key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT))return true
        }
        if(!grid.hasFocus() || detail!=null || titles.isEmpty())return false
        val cols=grid.numColumns.coerceAtLeast(1)
        val next=when(key){
            KeyEvent.KEYCODE_DPAD_UP -> if(pos<cols) return false else pos-cols
            KeyEvent.KEYCODE_DPAD_DOWN -> if(pos/cols==titles.lastIndex/cols) pos else minOf(pos+cols,titles.lastIndex)
            KeyEvent.KEYCODE_PAGE_DOWN,KeyEvent.KEYCODE_CHANNEL_DOWN,KeyEvent.KEYCODE_MEDIA_FAST_FORWARD ->
                if(pos/cols<titles.lastIndex/cols) minOf(pos+cols,titles.lastIndex) else pos
            KeyEvent.KEYCODE_PAGE_UP,KeyEvent.KEYCODE_CHANNEL_UP,KeyEvent.KEYCODE_MEDIA_REWIND ->
                if(pos>=cols) pos-cols else pos
            KeyEvent.KEYCODE_DPAD_LEFT -> if(pos%cols==0) return false else pos-1
            KeyEvent.KEYCODE_DPAD_RIGHT -> if(pos<titles.lastIndex) pos+1 else return false
            else -> return false
        }
        jump(next)
        return true
    }
    private var listing = 0
    private var ticket = 0
    private var job:Future<*>? = null
    private val grid = object:GridView(context) {
        // Android can clear child state_selected during a column-count change.
        // Draw the ring against the current child bounds after layout settles.
        private val ring=android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color=TvStyle.accent
            style=android.graphics.Paint.Style.STROKE
            strokeWidth=dp(3).toFloat()
        }
        override fun dispatchDraw(canvas:android.graphics.Canvas) {
            super.dispatchDraw(canvas)
            if(detail!=null || (!hasFocus() && rootView.findFocus()!=null)) return
            val card=getChildAt(pos-offset-firstVisiblePosition) ?: return
            val half=ring.strokeWidth/2
            val w=card.width*card.scaleX/2-half
            val h=card.height*card.scaleY/2-half
            val x=card.x+card.width/2f
            val y=card.y+card.height/2f
            val radius=dp(9).toFloat()
            canvas.drawRoundRect(x-w,y-h,x+w,y+h,radius,radius,ring)
        }
        init { numColumns=columns }
    }
    private val controls=LinearLayout(context)
    var restart:(Entry)->Unit={}
    fun allCached(source:Source,shows:Boolean)=cached(Key(source,shows,""))
    private val hero = LinearLayout(context)
    private val art = FittedArt(context,true)
    private val heading = label(29,Color.WHITE)
    private val description = label(16,Color.rgb(212,226,239))
    private val status = label(14,mint)
    private var focusCard:View?=null
    private val body = GridView(context)
    private val kind=label(14,mint)
    private val metadata=label(15,muted)
    private val versionButton:TextView=label(15,mint).apply {
        visibility=GONE
        isFocusable=true
        isClickable=true
        setPadding(dp(12),0,dp(12),0)
        background=GradientDrawable().apply {setColor(panel);cornerRadius=dp(9).toFloat()}
        setOnFocusChangeListener {_,focused->
            setTextColor(if(focused) TvStyle.canvas else mint)
            background=GradientDrawable().apply {setColor(if(focused) mint else panel);cornerRadius=dp(9).toFloat()}
        }
        setOnClickListener { chooseVersion() }
    }
    private fun chooseVersion(){
        val current=detail ?: return
        val variants=titles[pos].versions
        if(variants.isEmpty())return
        val names=variants.mapIndexed { i,item ->
            val ext=item.url.substringAfterLast('.', "").takeIf { !series && it.length in 1..8 }.orEmpty()
            (i+1).toString()+"   "+item.title+(if(ext.isBlank()) "" else "  ·  "+ext.uppercase())
        }
        android.app.AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("选择版本  ·  "+titles[pos].title)
            .setSingleChoiceItems(names.toTypedArray(),variants.indexOf(current)) { dialog,index ->
                dialog.dismiss()
                if(detail===current && current!==variants[index]) viewTitle(pos,variant=variants[index])
            }.show()
    }
    private fun updateVersions() {
        val current=detail ?: return
        val entry=titles[pos]
        val count=entry.versions.size
        heading.text=entry.title
        heading.setAutoSizeTextTypeUniformWithConfiguration(px(33),px(61),2,android.util.TypedValue.COMPLEX_UNIT_PX)
        versionButton.visibility=if(count>1) VISIBLE else GONE
        description.maxLines=2
        if(count>1) versionButton.text="切换版本  "+(entry.versions.indexOf(current)+1)+"/"+count+"    ›    "+current.title
    }
    private val seasonBar=label(15,mint)
    private val fallback=label(22,TvStyle.primary)
    val inDetail get()=detail!=null
    fun previewSpace(playing:Boolean) {
        heading.setPadding(0,0,if(playing) px(270) else 0,0)
        kind.setPadding(0,0,if(playing) dp(165) else 0,0)
    }
    private var retry = false
    private var pendingFocus = false
    private fun dp(x:Int) = (x*resources.displayMetrics.density).toInt()
    private fun label(size:Int,tint:Int) = TextView(context).apply {
        tvType(size)
        setTextColor(tint)
        gravity=Gravity.CENTER_VERTICAL
        ellipsize=TextUtils.TruncateAt.END
        maxLines=1
    }
    private fun selectedPoster():ImageView? {
        val card=grid.getChildAt(pos-offset-grid.firstVisiblePosition) as? LinearLayout
        return (card?.getChildAt(0) as? FrameLayout)?.getChildAt(1) as? ImageView
    }
    private fun showPosition() {
        if(detail!=null || pos !in titles.indices)return
        grid.invalidate()
        selectedPoster()?.let {backdrop.follow(it)}
        val selected=if(grid.hasFocus()) grid.getChildAt(pos-offset-grid.firstVisiblePosition) else null
        if(focusCard!==selected) {
            focusCard?.background=frame()
            selected?.background=GradientDrawable().apply { setColor(0xb0155058.toInt()); cornerRadius=dp(8).toFloat() }
            focusCard?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(110)?.start()
            focusCard=selected
            selected?.animate()?.scaleX(1.035f)?.scaleY(1.035f)?.setDuration(145)?.setInterpolator(tvEase)?.start()
        }
    }
    private fun frame() = StateListDrawable().apply {
        fun box(fill:Int,stroke:Int) = GradientDrawable().apply {
            setColor(fill)
            setStroke(dp(3),stroke)
            cornerRadius=dp(8).toFloat()
        }

        addState(intArrayOf(),box(Color.TRANSPARENT,Color.TRANSPARENT))
    }
    init {
        orientation=VERTICAL
        visibility=GONE
        addView(filters,LayoutParams(-1,px(110)))
        addView(status,LayoutParams(-1,dp(32)))
        images.ready={ if(it===selectedPoster() || it===art) backdrop.follow(it) }
        grid.apply {
            setOnFocusChangeListener { _,_ -> showPosition() }
            addOnLayoutChangeListener { _,l,t,r,b,oldL,oldT,oldR,oldB ->
                if((r-l != oldR-oldL || b-t != oldB-oldT) && r>l) post {
                    if(visibility==VISIBLE && detail==null) {
                        (adapter as? BaseAdapter)?.notifyDataSetChanged()
                        jump(pos)
                    }
                }
            }
            clipToPadding=false
            setPadding(dp(4),dp(4),dp(4),dp(4))
            horizontalSpacing=px(12)
            verticalSpacing=px(10)
            selector=ColorDrawable(Color.TRANSPARENT)
            isVerticalScrollBarEnabled=false
            setOnItemClickListener { _,_,i,_ -> viewTitle(if(!grid.isInTouchMode) pos else offset+i) }
            setOnItemLongClickListener { _,_,i,_ ->
                val chosen=if(!grid.isInTouchMode) pos else offset+i
                if(!series && titles[chosen].versions.isEmpty()) favorite(titles[chosen]) else viewTitle(chosen)
                true
            }
            onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
                override fun onNothingSelected(p:AdapterView<*>?) = Unit
                override fun onItemSelected(p:AdapterView<*>?,v:View?,i:Int,id:Long) {
                    showPosition()
                }
            }
        }
        addView(grid,LayoutParams(-1,0,1f))
        val canvas=FrameLayout(context)
        canvas.addView(art.apply{scaleType=ImageView.ScaleType.CENTER_CROP},-1,-1)
        canvas.addView(View(context).apply{
            background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(0xbb05070c.toInt(),0x1705080b))
        },-1,-1)
        canvas.addView(View(context).apply{
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0x33070910,0x9905070d.toInt(),0xff06070a.toInt()))
        },-1,-1)
        val about=LinearLayout(context).apply{
            orientation=VERTICAL;clipChildren=false;setPadding(px(76),px(34),px(65),0)
        }
        canvas.addView(about,-1,-1)
        about.put(pill("‹   返回"){back()},-2,53)
        about.put(kind,1100,40,0,44)
        heading.setTextSize(0,px(61).toFloat());heading.maxLines=1
        about.put(heading,-1,88)
        about.put(metadata,1340,38)
        description.setTextSize(0,px(21).toFloat())
        about.put(description,1100,69,0,8)
        controls.clipChildren=false
        about.put(controls,-1,92,0,20)
        seasonBar.setTextSize(0,px(29).toFloat())
        seasonBar.typeface=android.graphics.Typeface.DEFAULT_BOLD
        about.put(seasonBar,-1,76,0,26)
        body.selector=ColorDrawable(Color.TRANSPARENT)
        body.horizontalSpacing=px(18);body.verticalSpacing=px(16)
        body.isVerticalScrollBarEnabled=false
        body.clipToPadding=true
        about.addView(body,LayoutParams(-1,0,1f))
        hero.addView(canvas,LayoutParams(-1,-1))
        addView(hero,LayoutParams(-1,0,1f))
        body.setOnItemClickListener { _,_,i,_ ->
            val item=detail ?: return@setOnItemClickListener
            if(!series)recommendations.getOrNull(i)?.let{viewTitle(it)}
            else if(retry)viewTitle(pos,variant=item)
            else seasons.getOrNull(season)?.getOrNull(i)?.let(launch)
        }
        body.setOnItemLongClickListener {_,_,i,_->
            val item=if(series)seasons.getOrNull(season)?.getOrNull(i) else recommendations.getOrNull(i)?.let{titles[it]}
            item?.let(favorite);true
        }
    }


    class Location(val category:Entry, val titles:List<Entry>, val index:Int,
                   val seasons:List<List<Entry>>, val season:Int, val episode:Int, val plot:String,val version:Entry)
    fun location():Location? {
        val group=category ?: return null
        if(detail==null || pos !in titles.indices) return null
        return Location(group,titles,pos,seasons,season,body.selectedItemPosition,description.text.toString(),detail!!)
    }
    fun atTop() = if(detail!=null) body.selectedItemPosition<body.numColumns
        else pos < grid.numColumns
    fun clear() {
        pressedTitle=null
        focusCard=null
        offset=0

        listing++
        ticket++
        job?.cancel(true)
        images.cancel()
        grid.adapter=null
        body.adapter=null
        titles=emptyList()
        seasons=emptyList()
        src=null
        category=null
        filters.visibility=VISIBLE
        detail=null
        pendingFocus=false
        visibility=GONE
    }
    fun loading(text:String) {
        clear()
        visibility=VISIBLE
        status.visibility=VISIBLE
        status.text=text
        hero.visibility=GONE
        body.visibility=GONE
        grid.visibility=VISIBLE
    }
    fun browse(source:Source, isSeries:Boolean, group:Entry, focus:Boolean=false, saved:Location?=null) {
        if (src === source && series==isSeries && category===group && !retry && saved==null) {
            if(focus) enter()
            return
        }
        loading("正在加载  ·  "+group.title)
        src=source
        category=group
        series=isSeries
        retry=false
        pendingFocus=focus
        val token=ticket
        fun show(data:List<Entry>?) {
                if (token!=ticket) return
                if (data.isNullOrEmpty()) {
                    retry=true
                    status.text=if(data==null) "读取失败 · 确定重试或切换分类" else if(group.meta.startsWith("search:")) "没有匹配的片名 · 重新搜索" else "暂无内容 · 请选择其他分类"
                    return
                }
                titles=data
                pos=0
                offset=0
                status.visibility=GONE
                grid.adapter=object:BaseAdapter() {
                    override fun getCount()=(titles.size-offset).coerceIn(0,capacity)
                    override fun getItem(i:Int)=titles[offset+i]
                    override fun getItemId(i:Int)=i.toLong()
                    override fun getView(i:Int,old:View?,p:ViewGroup):View {
                        val card=old as? LinearLayout ?: card()
                        card.animate().cancel()
                        val focused=grid.hasFocus() && pos-offset==i
                        card.background=if(focused) GradientDrawable().apply { setColor(0xb0155058.toInt()); cornerRadius=dp(8).toFloat() } else frame()
                        val zoom=if(focused) 1.035f else 1f
                        card.scaleX=zoom
                        card.scaleY=zoom
                        val picture=card.getChildAt(0) as FrameLayout
                        val item=titles[offset+i]
                        (picture.getChildAt(0) as TextView).text=item.title
                        images.bind(picture.getChildAt(1) as ImageView,source,item.poster)
                        (card.getChildAt(1) as TextView).text=item.title
                        (card.getChildAt(2) as TextView).text=item.meta.split("·").joinToString(" · ") { part ->
                            val value=part.trim()
                            if(value.startsWith("★")) value.drop(1).trim().toDoubleOrNull()?.let { "★ %.1f".format(it) } ?: value else value
                        }.ifBlank { if(series) "剧集" else "电影" }
                        return card
                    }
                }
                showPosition()
                report()
                if(saved!=null) { jump(saved.index); viewTitle(saved.index,saved) }
                else if(pendingFocus) enter()
        }
        val requestId=listing
        val term=group.meta.takeIf { it.startsWith("search:") }?.removePrefix("search:").orEmpty()
        val key = Key(source,isSeries,if(term.isEmpty()) group.group else "search:$term")
        val hit = saved?.titles ?: cached(key)
        if (hit != null) { show(hit); return }
        job=io.submit {
            val data=runCatching {
                val all=if(term.isNotEmpty()) cached(Key(source,isSeries,"")) else null
                if(all!=null) all.filter { it.title.contains(term,true) || it.versions.any { v -> v.title.contains(term,true) } }
                else source.vodItems(isSeries,group,term) { first ->
                    val initial=VodVersions.group(first)
                post {
                    if (token == ticket) {
                        show(initial)

                    }
                }
            }.let(VodVersions::group) }.getOrNull()
            post {
                if (listing != requestId) return@post
                if (!data.isNullOrEmpty() && data.size <= 12000) cache.put(key,Cached(data))
                if (titles.isEmpty()) { show(data); return@post }
                if (data.isNullOrEmpty()) {
                    retry=true
                    status.visibility=VISIBLE
                    status.text="仅加载了前 30 部 · 重新选择分类重试"
                    return@post
                }
                val previous=detail ?: titles.getOrNull(pos)?.let { it.versions.firstOrNull() ?: it }
                titles=data
                val restored=data.indexOfFirst { it===previous || it.versions.any { v -> v===previous } }
                if(restored>=0 && restored!=pos) jump(restored)
                (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
                if(detail==null) { report(); showPosition() } else updateVersions()
            }
        }
    }
    private fun card() = LinearLayout(context).apply {
        orientation=VERTICAL
        layoutParams=AbsListView.LayoutParams(-1,-2)
        background=frame()
        setPadding(px(8),px(8),px(8),0)
        val picture=object:FrameLayout(context) {
            override fun onMeasure(widthSpec:Int,heightSpec:Int) {
                val w=MeasureSpec.getSize(widthSpec)
                super.onMeasure(widthSpec,MeasureSpec.makeMeasureSpec(minOf((w*3+1)/2,if(filters.layoutParams.height>px(120))px(255) else px(286)),MeasureSpec.EXACTLY))
            }
        }
        picture.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xff214157.toInt(),TvStyle.canvas)).apply { cornerRadius=dp(6).toFloat() }
        picture.clipToOutline=true
        picture.addView(label(14,Color.WHITE).apply {
            maxLines=4
            gravity=Gravity.CENTER
            setPadding(dp(6),0,dp(6),0)
        })
        picture.addView(object:ImageView(context) {
            init { scaleType=ScaleType.FIT_CENTER }
            override fun onDraw(canvas:android.graphics.Canvas) {
                if(drawable!=null) canvas.drawColor(TvStyle.canvas)
                super.onDraw(canvas)
            }
        })
        addView(picture,LayoutParams(-1,-2))
        addView(label(14,TvStyle.primary).apply { typeface=TvStyle.medium;maxLines=1 },LayoutParams(-1,dp(22)))
        addView(label(13,muted),LayoutParams(-1,0))
    }
    fun enter() {
        if (detail!=null) {
            if(series && seasons.isNotEmpty()) {
                val row=body.selectedItemPosition
                changeSeason(season)
                body.setSelection(row.coerceAtLeast(0))
            }
            if(series) body.requestFocus() else controls.getChildAt(0).requestFocus();return
        }
        if (titles.isEmpty()) { pendingFocus=true;return }
        pendingFocus=false
        grid.requestFocus()
        jump(pos)
    }
    private var recommendations=emptyList<Int>()
    private fun actions(item:Entry){
        controls.removeAllViews()
        val play=pill(if(series)"▶   播放剧集" else if(resume(item)>0)"▶   继续观看" else "▶   立即播放"){
            if(series){
                val eps=seasons.getOrNull(season)
                if(eps!=null)launch(eps.getOrNull(body.selectedItemPosition)?:eps.first()) else if(retry)viewTitle(pos,variant=item)
            }else launch(item)
        }
        play.minWidth=px(252);play.setPadding(px(22),0,px(22),0)
        controls.put(play,-2,74)
        if(!series)controls.put(pill("↺   从头播放"){restart(item)},-2,74,17)
        val star=pill(if(starred(item))"✓   已收藏" else "＋   加入收藏"){}
        star.setOnClickListener{favorite(item);star.text=if(starred(item))"✓   已收藏" else "＋   加入收藏"}
        controls.put(star,-2,74,17)
        if(series){
            val change=pill("选择季  ﹀"){
                if(seasons.isNotEmpty())android.app.AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert)
                    .setItems(seasons.map{"第 "+it.first().season+" 季"}.toTypedArray()){_,i->changeSeason(i);body.requestFocus()}.show()
            }
            controls.put(change,-2,74,17)
        }
        controls.put(versionButton,300,74,16)
        play.post{if(play.isShown)play.requestFocusFromTouch()}
    }
    private fun movieChoices(item:Entry) {
        recommendations=titles.indices.asSequence().filter{it!=pos && titles[it].title!=item.title}.take(21).toList()
        seasonBar.text=if(recommendations.isEmpty()) "" else "更多同类电影"
        choices(recommendations.map{titles[it].title})
    }
    private fun choices(labels:List<String>){
        body.adapter=object:BaseAdapter(){
            override fun getCount()=labels.size
            override fun getItem(i:Int)=labels[i]
            override fun getItemId(i:Int)=i.toLong()
            override fun getView(i:Int,old:View?,p:ViewGroup):View{
                val cell=LinearLayout(context).apply{
                    orientation=VERTICAL
                    layoutParams=AbsListView.LayoutParams(-1,px(if(series)236 else 305))
                    setPadding(px(6),px(6),px(6),px(6))
                    background=StateListDrawable().apply{
                        addState(intArrayOf(android.R.attr.state_selected),glass(0x14ffffff,20,Color.WHITE,4))
                        addState(intArrayOf(),glass(0,20,0))
                    }
                }
                val image=FittedArt(context).apply{background=glass(0x24ffffff,15);clipToOutline=true}
                val item=if(series) detail else recommendations.getOrNull(i)?.let{titles[it]}
                if(item!=null&&item.poster.isNotBlank())src?.let{images.bind(image,it,item.poster)}
                cell.put(image,-1,if(series)166 else 246)
                cell.put(copyLine(labels[i],20,true),-1,44)
                return cell
            }
        }
        body.setSelection(0)
    }


    private fun viewTitle(i:Int,saved:Location?=null,variant:Entry?=null) {
        val source=src ?: return
        val item=saved?.version ?: variant ?: titles[i].versions.firstOrNull() ?: titles[i]
        pos=i
        filters.visibility=GONE
        detail=item
        retry=false
        val token=++ticket

        grid.visibility=GONE
        hero.visibility=VISIBLE
        hero.alpha=0.3f
        hero.translationY=dp(10).toFloat()
        hero.animate().alpha(1f).translationY(0f).setDuration(190).setInterpolator(tvEase).start()
        body.visibility=VISIBLE
        status.visibility=GONE
        detailLayout()
        fallback.text=item.title
        heading.text=item.title
        kind.text=(if(series) "剧集" else "电影")+"    /    "+category?.title.orEmpty().substringAfterLast('|').trim()
        metadata.text=item.meta.split("·").joinToString("     ·     ") { part ->
            val value=part.trim()
            value.removePrefix("★").trim().toDoubleOrNull()?.takeIf { value.startsWith("★") }?.let { "★  %.1f".format(it) } ?: value
        }
        metadata.visibility=if(item.meta.isBlank()) GONE else VISIBLE
        updateVersions()
        description.text=saved?.plot ?: "正在获取简介…"
        body.setPadding(0,0,0,0)
        body.numColumns=if(series) 4 else 7
        body.layoutParams=LayoutParams(-1,px(if(series)236 else 305))
        actions(item)
        seasonBar.text=if(series) "正在读取选集…" else ""
        seasonBar.layoutParams.height=px(76)
        images.bind(art,source,item.poster)
        if(series && saved!=null && saved.seasons.isNotEmpty()) {
            seasons=saved.seasons
            changeSeason(saved.season)
            body.setSelection(saved.episode.coerceAtLeast(0))
            return
        }
        if (series) {
            seasons=emptyList()
            status.text="正在读取选集…"
            choices(listOf("正在加载…"))
        } else {
            movieChoices(item)
        }
        job=io.submit {
            if (series) {
                val result=runCatching { source.episodes(item) }.getOrNull()
                post {
                    if(ticket!=token)return@post
                    description.text=result?.first.orEmpty().ifBlank { "暂无剧集简介" }
                    val episodes=result?.second
                    if(episodes.isNullOrEmpty()){
                        retry=true
                        seasonBar.text=if(episodes==null) "读取失败" else "暂无可用剧集"
                        choices(listOf("重新加载"))
                    } else {
                        seasons=episodes.groupBy { it.season }.values.toList()
                        changeSeason(0)
                    }
                }
            } else {
                val text=runCatching { source.summary(item) }.getOrNull().orEmpty()
                post { if(ticket==token) description.text=text.ifBlank { "暂无电影简介" } }
            }
        }
    }
    private fun changeSeason(i:Int) {
        season=i.coerceIn(seasons.indices)
        val eps=seasons[season]
        val number="第 "+eps.first().season+" 季"
        seasonBar.text=(if(seasons.size>1) "‹   $number   ›" else number)+"     "+eps.size+" 集     "+
            (if(seasons.size>1) "上方选择季    " else "")+"方向键选集    长按收藏"
        val code=Regex("""(?i)^S[0-9]+E[0-9]+(?:[ ._–-]+|$)""")
        choices(eps.mapIndexed { index,episode ->
            val num=episode.episode.takeIf { it>0 } ?: index+1
            val prefix="第 "+num+" 集"
            val raw=episode.title.substringAfter(" · ").removePrefix(prefix).trim()
            val name=raw.removePrefix(detail?.title.orEmpty()).trimStart(' ','-','–',':')
                .replaceFirst(code,"").trim()
            val progress=resume(episode)
            val suffix=when { playing()==episode.url -> "▶  "; completed(episode) -> "已看完    "; progress>0 -> "续播 "+progress/60000+"分    "; else -> "" }
            suffix+prefix+if(name.isEmpty()) "" else "     "+name
        })
    }
    fun arrow(key:Int):Boolean {
        if(!hasFocus())return false
        val left=key==KeyEvent.KEYCODE_DPAD_LEFT
        if(detail!=null) {
            if(!body.hasFocus())return false
            val next=body.selectedItemPosition+if(left)-1 else 1
            if(next in 0 until body.count)body.setSelection(next)
            return true
        }
        if(filters.hasFocus())return false
        if(left && (pos-offset)%grid.numColumns.coerceAtLeast(1)==0) {categories();return true}
        return false
    }
    fun back():Boolean {
        if(detail!=null) {
            ++ticket
            job?.cancel(true)
            filters.visibility=VISIBLE
        detail=null
            retry=false
            hero.visibility=GONE
            body.visibility=GONE
            grid.visibility=VISIBLE
            val returnTo=pos
            val returnTicket=ticket
            (grid.adapter as? BaseAdapter)?.notifyDataSetChanged()
            jump(returnTo)
            status.visibility=GONE
            detailLayout()
            showPosition()
            enter()
            grid.postDelayed({
                if (ticket==returnTicket && detail==null && grid.isShown && returnTo in titles.indices) {
                    grid.requestFocusFromTouch()
                    jump(returnTo)
                    grid.post { if(ticket==returnTicket) showPosition() }
                }
            }, 60L)
            return true
        }
        if(grid.hasFocus()){categories();return true}
        pendingFocus=false
        return false
    }
    fun close(){clear();images.close()}
}
