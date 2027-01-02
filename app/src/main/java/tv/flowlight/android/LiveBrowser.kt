package tv.flowlight.android

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.*
import android.view.*
import android.widget.*
import android.text.TextUtils

/** Overlay on the existing PlayerView. Only confirmation hands a stream to the player. */
internal class LiveBrowser(ctx:Context, shared:GuideView, private val original:androidx.media3.ui.PlayerView,private val playingName:()->String?):LinearLayout(ctx){
    private fun dp(v:Int)=(resources.displayMetrics.density*v).toInt()
    private fun label(value:String,size:Int=16)=TextView(context).apply {
        text=value;tvType(size);setTextColor(Color.WHITE);gravity=Gravity.CENTER_VERTICAL
        isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
    }
    private val header=label("频道列表",22)
    private val subtitle=label("",14)
    private val foot=label("",13)
    private val guide=GuideView(ctx,shared)
    private fun list()=ListView(context).apply {
        divider=null;dividerHeight=px(8);selector=ColorDrawable(Color.TRANSPARENT)
        isVerticalScrollBarEnabled=false
    }
    private val categories=list()
    private val channels=list()
    private val columns=LinearLayout(ctx)
    private var groups=listOf<Pair<String,List<Entry>>>()
    private var tree:GroupTree?=null
    private var shortcuts=listOf<Pair<String,List<Entry>>>()
    private var leaves=emptyMap<String,List<Entry>>()
    private var nodes=listOf<GroupTree.Node>()
    private fun rebuild(node:GroupTree.Node){
        val t=tree?:return
        nodes=t.visible().drop(1).dropLast(1)
        groups=shortcuts+nodes.map{n->
            var first=n
            while(first.children.isNotEmpty())first=first.children.values.first()
            t.label(n) to leaves.getValue(first.raw!!)
        }
        selectGroup((shortcuts.size+nodes.indexOf(node)).let{if(it<shortcuts.size)0 else it})
    }
    private fun enterGroup(right:Boolean){
        val n=nodes.getOrNull(group-shortcuts.size)
        if(n!=null && n.children.isNotEmpty()){
            left=true
            rebuild(tree!!.enter(n,right))
        }else left=false
        paint()
    }
    private var group=0
    private var row=0
    private var current=""
    private var left=false
    private var timeline=false
    val inGuide get()=timeline
    private val switcher=pill("节目指南  ›"){switchMode()}.apply{isFocusable=false}
    private val logos=PosterLoader()
    private fun switchMode(){
        if(source==null || groups.isEmpty())return
        val entry=items[row]
        left=false
        if(timeline){
            rebuild(tree!!.reveal(entry.group))
        }else group=0
        row=items.indexOfFirst{it===entry}.coerceAtLeast(0)
        guide.clear()
        timeline=!timeline
        displayMode(timeline)
    }
    private var source:Source?=null
    private var pick:((Entry)->Unit)?=null
    private val items get()=groups[group].second
    private inner class Rows(val side:Boolean):BaseAdapter(){
        override fun getCount()=if(groups.isEmpty())0 else if(side)groups.size else items.size
        override fun getItem(i:Int)=if(side)groups[i].first else items[i].title
        override fun getItemId(i:Int)=i.toLong()
        override fun getView(i:Int,recycled:View?,parent:ViewGroup):View{
            val v=recycled as? LinearLayout ?: LinearLayout(context).apply {
                layoutParams=AbsListView.LayoutParams(-1,px(58))
                gravity=Gravity.CENTER_VERTICAL
                setPadding(px(10),0,px(10),0)
                if(!side)addView(StationLogo(context),LayoutParams(px(62),px(42)))
                addView(label("",15),LayoutParams(0,-1,1f).apply{if(!side)leftMargin=px(12)})
            }
            val focus=if(side)group==i&&left else row==i&&!left
            val on=if(side)i==group else current==items[i].url
            if(!side)(v.getChildAt(0) as StationLogo).bind(items[i],source,logos)
            val name=v.getChildAt(v.childCount-1) as TextView
            name.text=getItem(i)
            v.background=GradientDrawable().apply {
                cornerRadius=dp(10).toFloat()
                setColor(if(focus)Color.WHITE else if(on)0x48ffffff else 0x14ffffff)
            }
            name.setTextColor(if(focus)TvStyle.canvas else Color.WHITE)
            return v
        }
    }
    private val top=LinearLayout(ctx)
    private val info=LinearLayout(ctx).apply{orientation=VERTICAL}
    private val stage=LinearLayout(ctx).apply{gravity=Gravity.CENTER_VERTICAL}
    private val selectedName=copyLine("",38,true)
    private val programme=copyLine("",25,true)
    private val nextShow=copyLine("",20).apply{alpha=.8f}
    private val watchLabel=copyLine("",19).apply{setTextColor(0xff9cd8ff.toInt())}
    // Retain the decoder and its SurfaceView. Frame the existing video in the
    // guide opening without replacing the playback surface on every toggle.
    private val monitor=View(ctx)
    private var host:View?=null
    private val hole=android.graphics.RectF()
    private val clip=android.graphics.Path()
    private val frame=android.graphics.Rect()
    private val positionVideo=ViewTreeObserver.OnPreDrawListener{
        val layer=host
        val container=original.parent as View
        if(layer!=null && monitor.isShown && container.width>0 && container.height>0){
            frame.set(0,0,container.width,container.height)
            (layer as ViewGroup).offsetDescendantRectToMyCoords(container,frame)
            val scale=minOf(monitor.width.toFloat()/frame.width(),monitor.height.toFloat()/frame.height())
            val cx=stage.left+monitor.left+monitor.width/2f
            val cy=stage.top+monitor.top+monitor.height/2f
            layer.scaleX=scale;layer.scaleY=scale
            layer.translationX=cx-frame.exactCenterX()*scale-layer.left
            layer.translationY=cy-frame.exactCenterY()*scale-layer.top
            val w=frame.width()*scale/2f;val h=frame.height()*scale/2f
            if(hole.left!=cx-w || hole.top!=cy-h || hole.right!=cx+w || hole.bottom!=cy+h){
                hole.set(cx-w,cy-h,cx+w,cy+h)
                clip.reset();clip.addRoundRect(hole,px(20).toFloat(),px(20).toFloat(),android.graphics.Path.Direction.CW)
                invalidate()
            }
        }
        true
    }
    private fun frameVideo(){
        if(host!=null || !original.isShown)return
        var layer=original as View
        while(layer.parent!==parent)layer=layer.parent as? View?:return
        host=layer
        layer.pivotX=0f;layer.pivotY=0f
        viewTreeObserver.addOnPreDrawListener(positionVideo)
    }
    override fun draw(canvas:android.graphics.Canvas){
        val state=canvas.save()
        if(host!=null && !hole.isEmpty)canvas.clipOutPath(clip)
        super.draw(canvas)
        canvas.restoreToCount(state)
    }
    private fun returnVideo(){
        host?.let{
            if(viewTreeObserver.isAlive)viewTreeObserver.removeOnPreDrawListener(positionVideo)
            it.scaleX=1f;it.scaleY=1f;it.translationX=0f;it.translationY=0f
            it.resetPivot()
            host=null;hole.setEmpty();invalidate()
        }
    }

    private val cats=Rows(true)
    private val rows=Rows(false)
    init{
        orientation=VERTICAL;visibility=GONE;background=glass(0xf0151c2b.toInt(),28,0x48ffffff)
        setPadding(px(36),px(16),px(36),px(8))
        top.addView(header,LayoutParams(0,-1,1f))
        top.put(switcher,-2,44,0,7)
        top.put(pill("关闭"){hide()}.apply{isFocusable=false},-2,44,10,7)
        info.put(top,-1,56)
        info.put(subtitle,-1,42)
        info.put(selectedName,-1,60)
        info.put(programme,-1,45)
        info.put(nextShow,-1,39)
        info.put(watchLabel,-1,44,0,8)
        stage.addView(info,LayoutParams(0,-1,1f))
        stage.put(monitor,528,297,36)
        put(stage,-1,310)
        guide.onProgramme={now,next->
            programme.text=now
            nextShow.text=next
        }
        columns.addView(categories,LayoutParams(0,-1,36f).apply{rightMargin=dp(10)})
        columns.addView(channels,LayoutParams(0,-1,64f))
        addView(columns,LayoutParams(-1,0,1f))
        addView(guide,LayoutParams(-1,0,1f))
        foot.visibility=GONE
        categories.adapter=cats;channels.adapter=rows
        categories.setOnItemClickListener { _,_,i,_->selectGroup(i);enterGroup(false) }
        channels.setOnItemClickListener { _,_,i,_->row=i;confirm() }
        guide.setOnTouchListener { _,e->
            if(e.action==MotionEvent.ACTION_UP){
                guide.rowAt(e.y)?.let{row+=it;confirm()}
            };true
        }
    }
    fun show(src:Source?,all:List<Entry>,playing:Entry,preferred:String?,epg:Boolean,delimiter:String,
             favorites:Set<String>,recent:List<Entry>,playingUrl:String=playing.url,onPick:(Entry)->Unit){
        if(all.isEmpty())return
        source=src;current=playingUrl;pick=onPick;timeline=epg
        val byGroup=all.groupBy{it.group}
        val index=all.associateBy{it.url}
        shortcuts=buildList{
            add("全部频道" to all)
            val fav=all.filter{it.url in favorites}
            if(fav.isNotEmpty())add("我的收藏" to fav)
            val last=recent.mapNotNull{index[it.url]}.distinctBy{it.url}
            if(last.isNotEmpty())add("最近观看" to last)
        }
        leaves=byGroup
        val t=GroupTree(byGroup.mapValues{it.value.size},delimiter,mutableSetOf(),true)
        tree=t
        left=false
        rebuild(t.reveal(preferred?.takeIf{it.isNotEmpty() && it==playing.group}?:playing.group))
        if(epg){group=0;guide.resetTime()}
        row=items.indexOfFirst{it.url==playing.url}.coerceAtLeast(0)
        displayMode(epg)
    }
    private fun displayMode(epg:Boolean){
        switcher.visibility=if(source==null)GONE else VISIBLE
        switcher.text=if(epg)"‹  频道列表" else "节目指南  ›"
        header.text=if(epg)"节目指南" else "频道列表"
        val inset=px(if(epg)36 else 18)
        setPadding(inset,px(if(epg)14 else 12),inset,px(12))
        background=if(epg)GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xff22354b.toInt(),0xff101824.toInt(),0xff1b1a2c.toInt()))
            else glass(0xb70a1120.toInt(),30,0x55ffffff)
        stage.layoutParams=LayoutParams(-1,px(if(epg)310 else 68))
        listOf(subtitle,selectedName,programme,nextShow,watchLabel,monitor).forEach{it.visibility=if(epg)VISIBLE else GONE}
        if(!epg)returnVideo()
        watchLabel.text=playingName()?.let{"正在播放   ·   "+it}.orEmpty()
        if(epg && original.player==null)monitor.visibility=GONE
        foot.text=if(epg)"↑ ↓ 频道     ← → 时段     确定播放直播     返回关闭" else "← → 切换分栏    ↑ ↓ 浏览    确定换台    返回关闭"
        columns.visibility=if(epg)GONE else VISIBLE;guide.visibility=if(epg)VISIBLE else GONE
        layoutParams=FrameLayout.LayoutParams(if(epg)-1 else px(586),
            if(epg)-1 else (resources.displayMetrics.heightPixels*.87f).toInt(),Gravity.START or Gravity.CENTER_VERTICAL).apply{if(!epg)leftMargin=px(26)}
        visibility=VISIBLE
        if(epg && original.player!=null)frameVideo()
        translationX=if(epg)0f else -px(36).toFloat();alpha=if(epg)1f else .2f
        animate().alpha(1f).translationX(0f).setDuration(175).start()
        paint()
    }
    private fun selectGroup(i:Int){
        group=i;row=items.indexOfFirst{it.url==current}.coerceAtLeast(0)
    }
    private fun paint(){
        if(timeline){
            val e=items[row]
            selectedName.text=e.title
            subtitle.text=e.group.replace(GroupPath.SEP,'›')+"     ·     "+(row+1)+" / "+items.size
            source?.let{guide.bind(it,items,row)}
            return
        }
        cats.notifyDataSetChanged();rows.notifyDataSetChanged()
        categories.setSelectionFromTop(group,maxOf(0,categories.height/2-dp(24)))
        channels.setSelectionFromTop(row,maxOf(0,channels.height/2-dp(24)))
    }
    private fun confirm(){
        if(left){enterGroup(false);return}
        val action=pick;val entry=items[row];hide();action?.invoke(entry)
    }
    fun key(e:KeyEvent):Boolean{
        if(visibility!=VISIBLE)return false
        if(e.action!=KeyEvent.ACTION_DOWN)return true
        when(e.keyCode){
            KeyEvent.KEYCODE_BACK->if(e.repeatCount==0)hide()
            KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER->if(e.repeatCount==0)confirm()
            KeyEvent.KEYCODE_GUIDE,KeyEvent.KEYCODE_G,KeyEvent.KEYCODE_L->if(e.repeatCount==0)switchMode()
            KeyEvent.KEYCODE_DPAD_LEFT->if(timeline){if(!guide.rewind() && e.repeatCount==0)switchMode()} else if(left){nodes.getOrNull(group-shortcuts.size)?.let{tree?.up(it)}?.let{rebuild(it);paint()}} else {left=true;paint()}
            KeyEvent.KEYCODE_DPAD_RIGHT->if(timeline)guide.forward() else if(left){enterGroup(true)} else if(e.repeatCount==0)switchMode()
            KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_UP->{
                val d=if(e.keyCode==KeyEvent.KEYCODE_DPAD_DOWN)1 else -1
                if(left)selectGroup((group+d).coerceIn(groups.indices)) else row=(row+d).coerceIn(items.indices)
                paint()
            }
            else->return false
        };return true
    }
    fun hide(){returnVideo();logos.cancel();animate().cancel();visibility=GONE;guide.clear();pick=null;source=null;groups=emptyList();tree=null;leaves=emptyMap();nodes=emptyList();shortcuts=emptyList();cats.notifyDataSetChanged();rows.notifyDataSetChanged()}
    fun release(){hide();logos.close();guide.release()}
}
