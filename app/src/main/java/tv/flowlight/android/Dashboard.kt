package tv.flowlight.android

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.*

internal class Dashboard(ctx:Context):ScrollView(ctx) {
    private var primary:View?=null
    fun enter() { if(waiting) enterWhenReady=true else primary?.requestFocus() }
    var hasPreview=false
    lateinit var backdrop:Backdrop
    private val images=PosterLoader()
    private val stack=LinearLayout(ctx).apply { orientation=LinearLayout.VERTICAL;clipChildren=false }
    private val mint = TvStyle.accent
    private val ink = TvStyle.primary
    private fun dp(v:Int)=(resources.displayMetrics.density*v).toInt()
    private fun label(t:String,size:Int,color:Int)=TextView(context).apply {
        text=t; tvType(size);setTextColor(color)
        gravity=Gravity.CENTER_VERTICAL
        maxLines=1
        ellipsize=android.text.TextUtils.TruncateAt.END
    }
    init {
        addView(stack)
        visibility=GONE
        isVerticalScrollBarEnabled=false
    }
    internal class Card(val source:Source,val entry:Entry,val favorite:Boolean,val position:Long)
    internal class Feed(val sources:List<Source>,val recent:List<Card>,val stars:List<Card>)
    companion object {
        fun collect(sources:List<Source>,vault:Vault,includeCompleted:Boolean=false):Feed {
            val recent=mutableListOf<Card>()
            val stars=mutableListOf<Card>()
            for(source in sources) {
                for(favorite in listOf(false,true)) {
                    if(Thread.currentThread().isInterrupted) throw InterruptedException()
                    val entries=runCatching { vault.saved(source.key,favorite) }.getOrDefault(emptyList())
                    for(item in entries.distinctBy { it.url }) {
                        if(item.url.isBlank()) continue
                        if(!includeCompleted && !favorite && !item.live && vault.completed(source.key,item)) continue
                        val pos=if(item.live) 0L else vault.position(source.key,item)
                        (if(favorite) stars else recent).add(Card(source,item,favorite,pos))
                    }
                }
            }
            return Feed(sources,recent.sortedByDescending { it.entry.watchedAt },stars)
        }
    }
    private var filter:String?=null
    private var selected:Pair<String,String>?=null
    private var waiting=false
    private var enterWhenReady=false
    fun loading() {
        waiting=true
        enterWhenReady=false
        visibility=VISIBLE
        primary=null
        stack.removeAllViews()
        stack.put(label("正在读取本地观看记录…",15,TvStyle.secondary),-1,44)
    }
    private var featuredIndex=0
    var mode=0
    var toggle:(Card)->Unit={}
    var scopeButton:TextView?=null
    var pickScope:()->Unit={}
    fun render(feed:Feed,focusContent:Boolean,go:(Int)->Unit,watch:(Card)->Unit){
        images.cancel();stack.removeAllViews();visibility=VISIBLE;waiting=false
        val chosen=feed.sources.find{it.key==filter}
        filter=chosen?.key
        scopeButton?.text=(chosen?.label?:"全部片源")+"  ﹀"
        pickScope={
            android.app.AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("筛选首页").setSingleChoiceItems((listOf("全部片源")+feed.sources.map{it.label}).toTypedArray(),feed.sources.indexOf(chosen)+1){d,i->
                    d.dismiss();filter=feed.sources.getOrNull(i-1)?.key;featuredIndex=0;render(feed,true,go,watch)
                }.show()
        }
        val recent=feed.recent.filter{chosen==null||it.source.key==chosen.key}
        val stars=feed.stars.filter{chosen==null||it.source.key==chosen.key}
        val cards=(recent+stars).distinctBy{it.entry.url}.sortedBy{it.entry.live}.take(4)
        featuredIndex=featuredIndex.coerceIn(0,maxOf(0,cards.lastIndex))
        val hero=FrameLayout(context)
        val photo=FittedArt(context,true)
        hero.addView(photo,-1,-1)
        hero.addView(View(context).apply{background=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(0xb0080911.toInt(),0x08080a10))},-1,-1)
        hero.addView(View(context).apply{background=shade()},-1,-1)
        val info=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
        val tag=copyLine("流 光 精 选     /     F L O W T V",18,true)
        val title=copyLine("",68,true)
        val facts=copyLine("",21)
        val note=copyLine("",22)
        val controls=LinearLayout(context).apply{clipChildren=false}
        val dots=copyLine("",20)
        val play=pill("▶  立即播放"){
            cards.getOrNull(featuredIndex)?.let(watch)?:go(if(feed.sources.isEmpty())6 else 1)
        }
        play.setOnFocusChangeListener{_,on->
            play.background=glass(Color.WHITE);play.setTextColor(Color.BLACK)
            play.animate().scaleX(if(on)1.07f else 1f).scaleY(if(on)1.07f else 1f).setDuration(150).start()
            play.foreground=if(on)glass(0,40,Color.BLACK,4) else null
            if(on)post{smoothScrollTo(0,0)}
        }
        play.background=glass(Color.WHITE);play.setTextColor(Color.BLACK)
        fun update(){
            val card=cards.getOrNull(featuredIndex)
            val e=card?.entry
            photo.tag=null;photo.setImageResource(R.drawable.flow_night)
            if(card!=null && !card.entry.live && card.entry.poster.isNotBlank())images.bind(photo,card.source,card.entry.poster)
            title.text=e?.title?.let(::cleanTitle)?:"流光影院"
            facts.text=if(card==null)"FlowTV     ·     家庭影院" else (if(e?.live==true)"直播" else if(e?.episode!=0 || e.title.contains(" 季 · "))"剧集" else "电影")+"     ·     "+card.source.label
            note.text=e?.meta?.ifBlank{e.group.ifBlank{if(card.position>0)"已观看 "+card.position/60000+" 分钟" else "从观看记录中继续播放"}}?:if(feed.sources.isEmpty())"添加片源，开始观看" else "直播频道、电影与剧集"
            play.text=when{card==null->if(feed.sources.isEmpty())"＋  添加片源" else "▶  浏览直播";card.position>0->"▶  继续观看";else->"▶  立即播放"}
            dots.text=cards.indices.joinToString("  "){if(it==featuredIndex)"━" else "•"}
        }
        update();primary=play
        play.minWidth=px(220);play.setPadding(px(23),0,px(23),0)
        controls.put(play,-2,64,6)
        controls.put(pill(if(cards.isEmpty())"电影" else "更多信息"){
            val card=cards.getOrNull(featuredIndex)
            if(card==null)go(2) else android.app.AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert).setTitle(card.entry.title)
                .setMessage(listOf(card.source.label,card.entry.group,card.entry.meta).filter{it.isNotBlank()}.joinToString("\n"))
                .setPositiveButton("播放"){_,_->watch(card)}.setNegativeButton("返回",null).show()
        },-2,57,15)
        if(cards.size>1)for(step in listOf(-1,1)){
            controls.put(pill(if(step<0)"‹" else "›"){featuredIndex=(featuredIndex+step+cards.size)%cards.size;update()}.apply{setPadding(0,0,0,0);setTextSize(0,px(32).toFloat())},57,57,14)
        }
        info.put(tag,-1,30);info.put(title,-1,96);info.put(facts,-1,42);info.put(note,-1,42);info.put(controls,-1,81,0,12)
        hero.addView(info,FrameLayout.LayoutParams(px(1120),-2).apply{leftMargin=px(76);topMargin=px(163)})
        hero.addView(dots,FrameLayout.LayoutParams(-2,-2,Gravity.BOTTOM or Gravity.END).apply{rightMargin=px(90);bottomMargin=px(52)})
        if(mode==0)stack.put(hero,-1,514) else primary=null
        fun rail(name:String,entries:List<Card>,live:Boolean){
            if(entries.isEmpty())return
            stack.put(copyLine(name,30,true),-1,60,70)
            val row=LinearLayout(context)
            entries.take(if(mode==0)24 else 32).forEachIndexed{i,c->
                val cell=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
                val pic=landscape(c.entry,c.source,images,316,178,live,true){watch(c)}
                if(primary==null)primary=pic
                pic.setOnLongClickListener{toggle(c);true}
                cell.put(pic,316,178)
                cell.put(copyLine(cleanTitle(c.entry.title),21,true),316,32,0,6)
                cell.put(copyLine(c.source.label+if(c.position>0)"   ·   已看 "+c.position/60000+" 分钟" else "",18).apply{alpha=.7f},316,26)
                row.put(cell,316,244,if(i==0)0 else 22)
            }
            stack.put(strip(row).apply{if(hasPreview && mode!=0)setPadding(px(68),0,px(340),0)},-1,265)
            if(mode!=0 && entries.size>32)rail(name+"  ·  更多",entries.drop(32),live)
        }
        if(mode!=0){
            val list=if(mode==4)stars else recent
            if(mode==5 && list.isNotEmpty())historyGrid(list,watch) else if(mode==4){
                rail("收藏影视",list.filterNot{it.entry.live},false)
                rail("收藏频道",list.filter{it.entry.live},true)
            }
            if(list.isEmpty()){
                stack.put(copyLine(if(mode==4)"我的收藏" else "观看历史",38,true),-1,100,70)
                stack.put(copyLine(if(mode==4)"长按确定，将频道或影片加入收藏" else "播放过的影片和频道会显示在这里",23),-1,54,70)
                val start=pill("浏览电影"){go(2)}
                primary=start;stack.put(start,-2,58,70,34)
            }
        } else {
        rail("继续观看",recent.filterNot{it.entry.live},false)
        rail("最近直播",recent.filter{it.entry.live},true)
        if(recent.isEmpty())rail("我的收藏",stars,false)
        if(cards.isEmpty()){
            stack.put(copyLine("我的媒体库",30,true),-1,65,70)
            val row=LinearLayout(context)
            listOf("直播","电影","剧集","收藏","历史").forEachIndexed{i,name->row.put(pill(name){go(i+1)},260,145,if(i==0)0 else 20)}
            stack.put(strip(row),-1,180)
        }
        }
        scrollTo(0,0)
        if(focusContent||enterWhenReady) primary?.requestFocusFromTouch()
        enterWhenReady=false
    }
    private fun historyGrid(items:List<Card>,watch:(Card)->Unit){
        val bar=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        bar.put(copyLine("观看历史",31,true),205,64)
        val wall=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
        val posterHeight=if(hasPreview)252 else 276
        stack.put(bar,-1,if(hasPreview)164 else 118,50)
        stack.put(wall,-1,(posterHeight+57)*2,50)
        var window=0
        var list=items
        val tabs=mutableListOf<TextView>()
        var modeIndex=0
        fun draw(target:Int=-1){
            wall.removeAllViews()
            var focus:View?=null
            for(i in window until minOf(window+14,list.size)){
                val c=list[i]
                if(i%7==0)wall.put(LinearLayout(context).apply{clipChildren=false},-1,posterHeight+57)
                val row=wall.getChildAt(wall.childCount-1) as LinearLayout
                val cell=LinearLayout(context).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
                val pic=landscape(c.entry,c.source,images,190,posterHeight,c.entry.live,true){watch(c)}
                if(i==window)primary=pic
                if(i==target)focus=pic
                pic.setOnLongClickListener{toggle(c);true}
                pic.setOnKeyListener{_,key,event->
                    val delta=when(key){
                        android.view.KeyEvent.KEYCODE_DPAD_UP,android.view.KeyEvent.KEYCODE_PAGE_UP -> -7
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN,android.view.KeyEvent.KEYCODE_PAGE_DOWN -> 7
                        else -> 0
                    }
                    if(delta==0)false else{
                        if(event.action==android.view.KeyEvent.ACTION_DOWN){
                            if(i+delta<0)tabs[modeIndex].requestFocus()
                            else if(delta<0 || i/7<list.lastIndex/7){
                                val next=minOf(i+delta,list.lastIndex)
                                if(next !in window until window+14){
                                    window+=delta
                                    draw(next)
                                }else ((wall.getChildAt((next-window)/7) as LinearLayout).getChildAt(next%7) as LinearLayout).getChildAt(0).requestFocus()
                            }
                        }
                        true
                    }
                }
                cell.put(pic,190,posterHeight)
                cell.put(copyLine(cleanTitle(c.entry.title),18,true),190,28,0,3)
                cell.put(copyLine(if(c.position>0)"已看 "+c.position/60000+" 分钟" else c.source.label,16).apply{alpha=.7f},190,22)
                row.put(cell,190,posterHeight+56,if(i%7==0)0 else 28)
            }
            focus?.requestFocus()
        }
        listOf("全部" to items,"影视" to items.filterNot{it.entry.live},"直播" to items.filter{it.entry.live}).forEach{(title,data)->
            if(data.isNotEmpty()){
                val index=tabs.size
                val tab=pill(title){
                    tabs[modeIndex].text=tabs[modeIndex].text.toString().removePrefix("✓ ")
                    modeIndex=index;tabs[index].text="✓ "+title
                    window=0;list=data;draw()
                    primary?.requestFocusFromTouch()
                }
                if(index==0)tab.text="✓ "+title
                tabs.add(tab);bar.put(tab,135,52,14)
            }
        }
        draw()
    }

    fun close()=images.close()
}
