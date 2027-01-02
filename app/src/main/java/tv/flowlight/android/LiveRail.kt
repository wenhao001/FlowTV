package tv.flowlight.android
import android.content.Context
import android.view.*
import android.widget.*

internal class LiveRail(ctx:Context):LinearLayout(ctx){
    private val images=PosterLoader()
    private val tag=copyLine("",20,true).apply{setTextColor(0xffff867f.toInt())}
    private val name=copyLine("",57,true)
    private val desc=copyLine("",21).apply{alpha=.8f}
    private val actions=LinearLayout(ctx)
    private val groups=LinearLayout(ctx)
    private val cards=LinearLayout(ctx)
    private var selected:View?=null
    private var entries=emptyList<Entry>()
    private var index=0
    private var tabs=listOf<Pair<String,List<Entry>>>()
    private var tab=0
    private var from=0
    private var tabStart=0
    private lateinit var src:Source
    fun atActions()=actions.hasFocus()
    var lookup:(Entry,(String)->Unit)->Unit={_,_->}
    private var lookupTask:Runnable?=null
    var pick:(Entry)->Unit={}
    var browse:(Entry,Boolean)->Unit={_,_->}
    var favorite:(Entry)->Unit={}
    var search:()->Unit={}
    var classic:()->Unit={}
    var changeSource:()->Unit={}
    var refresh:()->Unit={}
    init{
        orientation=VERTICAL;visibility=GONE;clipChildren=false
        put(tag,760,35,70,93);put(name,760,85,70);put(desc,760,40,70)
        actions.clipChildren=false
        actions.put(pill("☰  频道列表"){entries.getOrNull(index)?.let{browse(it,false)}},-2,58)
        actions.put(pill("▦  节目指南"){entries.getOrNull(index)?.let{browse(it,true)}},-2,58,12)
        actions.put(pill("搜索频道"){search()},-2,58,12)
        actions.put(pill("三栏预览"){classic()},-2,58,12)
        put(actions,795,62,70,23)
        put(strip(groups),-1,73,0,62)
        put(strip(cards),-1,183,0,0)
    }
    fun bind(source:Source,all:List<Entry>,fav:List<Entry>,recent:List<Entry>,current:String?,preferred:String?=null){
        src=source
        val byUrl=all.associateBy{it.url}
        tabs=buildList {
            add("全部频道" to all)
            listOf("我的收藏" to fav,"最近观看" to recent).forEach{(key,list)->
                val valid=list.mapNotNull{byUrl[it.url]}.distinctBy{it.url}
                if(valid.isNotEmpty())add(key to valid)
            }
            all.groupBy{it.group}.forEach{(n,list)->if(n.isNotBlank())add(n to list)}
        }
        tab=tabs.indexOfLast{it.first==preferred && it.second.any{v->v.url==current}}.coerceAtLeast(0);tabStart=tab/24*24
        index=tabs[tab].second.indexOfFirst{it.url==current}.coerceAtLeast(0)
        from=index/24*24
        populate();drawTabs();post{selected?.let{it.requestRectangleOnScreen(android.graphics.Rect(0,0,it.width,it.height),true)}}
    }
    private fun drawTabs(){
        groups.removeAllViews()
        fun add(t:String,action:()->Unit){
            groups.put(pill(t,action).apply{maxWidth=px(320);setTextSize(0,px(19).toFloat())},-2,50,if(groups.childCount==0)0 else 11)
        }
        if(tabStart>0)add("‹ 上一组"){tabStart-=24;drawTabs();groups.getChildAt(0).requestFocus()}
        for(i in tabStart until minOf(tabStart+24,tabs.size)){
            val pair=tabs[i]
            add(pair.first+"  "+pair.second.size){
                tab=i;index=0;from=0;populate();enter()
            }
            val chip=groups.getChildAt(groups.childCount-1)
            if(tab==i)chip.post{chip.requestRectangleOnScreen(android.graphics.Rect(0,0,chip.width,chip.height),true)}
            chip.foreground=if(tab==i)glass(0x21ffffff,28) else null
        }
        if(tabStart+24<tabs.size)add("更多 ›"){tabStart+=24;drawTabs();groups.getChildAt(1).requestFocus()}
        add("刷新目录"){refresh()};add("切换片源"){changeSource()}
    }
    private fun populate(){
        images.cancel();cards.removeAllViews()
        entries=tabs[tab].second
        if(entries.isEmpty())return
        fun highlight(i:Int){
            index=i;val e=entries[i]
            tag.text="●    直 播     /     "+tabs[tab].first
            name.text=e.title
            desc.text=src.label+"     ·     确定预览，再次确认进入全屏"
            lookupTask?.let{removeCallbacks(it)}
            lookupTask=Runnable{if(isShown)lookup(e){if(entries.getOrNull(index)===e)desc.text=it+"   ·   "+src.label}}.also{postDelayed(it,300)}
        }
        highlight(index)
        if(from>0)cards.put(pill("‹ 上一页"){from-=24;index=from+23;populate();enter()},-2,60)
        for(i in from until minOf(entries.size,from+24)){
            val e=entries[i]
            val button=landscape(e,src,images,266,151,true){highlight(i);pick(e)}
            val listener=button.onFocusChangeListener
            button.setOnFocusChangeListener{v,on->listener?.onFocusChange(v,on);if(on){selected=v;highlight(i)}}
            button.setOnLongClickListener{favorite(e);true}
            if(i==index)selected=button
            cards.put(button,266,151,if(cards.childCount==0)0 else 22)
        }
        if(from+24<entries.size)cards.put(pill("下一页 ›"){from+=24;index=from;populate();enter()},-2,60,22)
        for(i in 0 until groups.childCount)groups.getChildAt(i).foreground=if(i==tab-tabStart+(if(tabStart>0)1 else 0))glass(0x21ffffff,28) else null
    }
    fun key(k:Int):Boolean{
        if(k==KeyEvent.KEYCODE_DPAD_UP && cards.hasFocus())return groups.getChildAt((tab-tabStart+if(tabStart>0)1 else 0).coerceIn(0,groups.childCount-1)).requestFocus()
        if(k==KeyEvent.KEYCODE_DPAD_DOWN && groups.hasFocus()){enter();return true}
        if(k==KeyEvent.KEYCODE_DPAD_UP && groups.hasFocus())return actions.getChildAt(0).requestFocus()
        if(k==KeyEvent.KEYCODE_DPAD_DOWN && actions.hasFocus())return groups.getChildAt(0).requestFocus()
        return false
    }
    fun shortcut(epg:Boolean){entries.getOrNull(index)?.let{browse(it,epg)}}
    fun enter(){selected?.requestFocusFromTouch()}
    fun close()=images.close()
}
