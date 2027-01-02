package tv.flowlight.android

import org.json.JSONObject
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.*
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import java.util.concurrent.Executors
import java.util.concurrent.Future

class MainActivity : Activity() {
    private val navy = TvStyle.canvas
    private val panel = TvStyle.surface
    private val mint = TvStyle.accent
    private val muted = TvStyle.secondary
    private lateinit var root: FrameLayout
    private lateinit var layout: LinearLayout
    private lateinit var nav: LinearLayout
    private lateinit var topBar: LinearLayout
    private val liveBrowser by lazy { LiveBrowser(this,guide,video){current?.title} }
    private var consumeBack=false
    private lateinit var column: LinearLayout
    private lateinit var preview: LinearLayout
    private lateinit var screen: FrameLayout
    private lateinit var video: PlayerView
    private lateinit var caption: TextView
    private lateinit var title: TextView
    private lateinit var hint: TextView
    private lateinit var sourceTitle: TextView
    private lateinit var list: ListView
    private val dates by lazy { SourceDates(applicationContext) {
        reconcileDates()
    } }
    private var menuSources = emptyList<Source>()
    private fun available() = sources.filterNot(dates::expired)
    private fun selectAvailable() {
        if (dates.expired(active) || active == null) activate(available().firstOrNull())
    }
    private fun reconcileDates() {
        if (isDestroyed || isFinishing) return
        // A running stream is left alone. Its catalog is inaccessible until renewal.
        if (!full && (dates.expired(active) || active == null && available().isNotEmpty())) {
            selectAvailable()
            if (page != 6) open(page)
            else sourceTitle.text = active?.label ?: "暂无可用片源"
        }
        if (!full && page in 2..3 && dates.expired(vodSource)) open(page)
        if (page == 6) {list.invalidateViews();if(!full) sourceSummary(list.selectedItemPosition)}
        if (full && drawer.visibility == View.VISIBLE) {
            if (level == Level.SOURCES) {
                val focused = menuSources.getOrNull(drawer.focusIndex)?.key
                if (menuSources != available()) sourceMenu(focused)
                else drawer.refreshDates()
            } else if (dates.expired(browsing)) sourceMenu()
        }
    }
    private val expiryTick = object : Runnable {
        override fun run() {
            dates.checkIfDue(active)
            reconcileDates()
            root.postDelayed(this,30000L)
        }
    }
    private fun expiryLine(src: Source?) = src?.takeIf { it.xtream }?.let { dates.line(it) }

    private lateinit var vault: Vault
    private val prefs by lazy { getSharedPreferences("tv_preferences", 0) }
    private val io = Executors.newFixedThreadPool(2)
    private var request: Future<*>? = null
    private var revision = 0
    private var sources = emptyList<Source>()
    private var active: Source? = null
    private var locked = false
    private var page = 0
    private var parentList: List<Entry> = emptyList()
    private var group: String? = null
    private lateinit var shelf: VodShelf
    private var vodSource: Source? = null
    private fun chooseVod() {
        val options = available().filter { it.xtream }
        if (options.isEmpty()) { open(6); return }
        val current = vodSource?.key
        AlertDialog.Builder(this).setTitle("选择点播片源")
            .setSingleChoiceItems(options.map { it.label }.toTypedArray(), options.indexOfFirst { it.key==current }) { dialog,i ->
                dialog.dismiss()
                val chosen = options[i]
                if (!dates.expired(chosen)) {
                    prefs.edit().putString("vodOwner",chosen.key).apply()
                    open(page)
                }
            }.setNegativeButton("取消",null).show()
    }
    private var vodGroups = emptyList<Entry>()
    private val loadGroup = Runnable { if (side.hasFocus()) selectCategory(false) }

    private var vodTree:GroupTree?=null
    private var vodNodes=emptyList<GroupTree.Node>()
    private var byPath=emptyMap<String,Entry>()
    private var vodFocus:GroupTree.Node?=null
    private val searchVod=GroupTree.Node("搜索片名",null,"")
    private val recentTerms=mutableMapOf<Pair<String,Int>,List<String>>()
    private data class Found(val source:Source,val term:String,val entries:List<Entry>,val entry:Entry)
    private var found:Found?=null
    private var lookupDialog:TvSearch?=null
    private fun searchTitles(scope:Int=page){
        if(lookupDialog?.isShowing==true)return
        val valid=available()
        val live=active?.takeIf{it in valid}?:valid.firstOrNull()
        val vod=vodSource?.takeIf{it in valid}?:valid.firstOrNull{it.xtream && it.key==prefs.getString("vodOwner",null)}
            ?:live?.takeIf{it.xtream}?:valid.firstOrNull{it.xtream}
        val targets=buildMap<Int,Source>{
            if(live!=null && scope in 0..1)put(1,live)
            if(vod!=null){if(scope==0||scope==2)put(2,vod);if(scope==0||scope==3)put(3,vod)}
        }
        if(targets.isEmpty()){notifyUser("请先添加可用片源");open(6);return}
        val key=targets.values.joinToString{it.key} to scope
        val history=recentTerms[key].orEmpty()
        val channels=parentList.takeIf{page==1 && it.isNotEmpty() && live===active}
        val filmPool=vod?.let{shelf.allCached(it,false)}
        val seriesPool=vod?.let{shelf.allCached(it,true)}
        side.removeCallbacks(loadGroup)
        lookupDialog=TvSearch(this,scope,targets,history,{type,src->
            when(type){
                1->channels?:visibleChannels(src,catalogs.read(src)?.items?.takeIf{it.isNotEmpty()}?:LiveChannels.merge(src.catalog(0)))
                2->filmPool?:src.vodItems(false,Entry("全部电影"))
                else->seriesPool?:src.vodItems(true,Entry("全部剧集"))
            }
        },video.takeIf{engine!=null && firstFrame && engine?.playerError==null}){type,src,e,hits,q->
            if(q.isNotBlank())recentTerms[key]=(listOf(q)+history).distinct().take(4)
            if(src !in available()){notifyUser("片源已变更");return@TvSearch}
            if(type==1){
                if(active!==src)activate(src)
                if(page!=1 || browsing!==src)open(1)
                revision++
                catalogJob?.cancel(true)
                browsing=src
                val row=if(wideLive || e.group.isEmpty())hits.indexOf(e)
                    else hits.asSequence().filter{it.group==e.group}.indexOf(e)
                installTree(src,hits,e.group,position=row)
                play(e,row,src)
            }else open(type,hit=Found(src,q,hits,e))
        }.also{it.show()}
    }
    private val switchVod=GroupTree.Node("切换点播片源",null,"")
    private fun renderCategories(node:GroupTree.Node) {
        val tree=vodTree ?: return
        val src=vodSource ?: return
        vodFocus=node
        val nodes=tree.visible().toMutableList().apply { add(1,switchVod); add(0,searchVod) }
        vodNodes=nodes
        fun path(n:GroupTree.Node)=if(n.raw=="") vodGroups.last().title else n.path
        val marked=origin?.takeIf { it.page==page && src.key==currentOwner }?.location
            ?.let { nodes.indexOf(tree.leaf(it.category.meta)) } ?: -1
        side.show(nodes.map {
            when {
                it===searchVod -> if(page==3) "搜索剧集" else "搜索电影"
                it===switchVod -> "⇄  "+it.name
                it.raw=="" -> path(it)
                else -> tree.label(it)
            }
        },menus[page]+"分组",path(node),"← 上级    → 进入",marked,nodes.indexOf(node),
            onFocus={ index ->
                val focused=nodes[index]
                vodFocus=focused
                side.path(path(focused))
                side.removeCallbacks(loadGroup)
                if(side.hasFocus() && !full && focused.raw!=null) side.postDelayed(loadGroup,260)
            }) { selectCategory(true,index=it) }
    }
    private fun categoryUp():Boolean {
        val node=vodNodes.getOrNull(side.focusIndex) ?: return false
        val parent=vodTree?.up(node) ?: return false
        side.removeCallbacks(loadGroup)
        renderCategories(parent)
        return true
    }
    private fun selectCategory(enter:Boolean,right:Boolean=false,index:Int=side.focusIndex) {
        side.removeCallbacks(loadGroup)
        val src=vodSource ?: return
        val tree=vodTree ?: return
        val node=vodNodes.getOrNull(index) ?: return
        if(full || page !in 2..3 || dates.expired(src)) return
        if(node===searchVod){ if(enter) searchTitles(); return }
        if(node===switchVod) { if(enter) chooseVod(); return }
        if(node===tree.refresh) { if(enter) { shelf.refresh(src,page==3); open(page) }; return }
        if(node.raw==null) {
            if(enter) renderCategories(tree.enter(node,right))
            return
        }
        val selected=byPath[node.raw] ?: return
        sourceTitle.text=src.label+"   /   "+pathForCategory(node,selected)
        shelf.browse(src,page==3,selected,enter)
    }
    private fun pathForCategory(node:GroupTree.Node,item:Entry)=if(item.meta.isEmpty()) item.title else node.path
    private fun installCategories(src:Source,groups:List<Entry>,saved:VodShelf.Location?=null) {
        vodSource=src
        vodGroups=groups
        vodLayout(true);chrome()
        byPath=groups.associateBy { it.meta }
        val tree=GroupTree(byPath.keys.filter { it.isNotEmpty() }.associateWith { 1 },
            groupDelimiter(src),expansions.getOrPut(src.key+"#"+page){mutableSetOf()},true)
        vodTree=tree
        val match=found?.takeIf{it.source===src}
        found=null
        val target=match?.let{VodShelf.Location(Entry("搜索 · "+it.term,meta="search:"+it.term),it.entries,it.entries.indexOf(it.entry).coerceAtLeast(0),emptyList(),0,0,"",it.entry)}?:saved
        val selected=target?.category ?: groups.lastOrNull{it.meta.isBlank()} ?: groups.first()
        val node=if(selected.meta.startsWith("search:")) searchVod else tree.reveal(selected.meta)
        val keepMenu=nav.hasFocus() && saved==null
        val keepPreview=screen.hasFocus()
        renderCategories(node)
        if(!keepMenu) nav.visibility=View.VISIBLE
        libraryBar(src,groups,selected);chrome()
        if(!keepPreview && target==null) shelf.filters.post{if(shelf.filters.isShown && !full && !(browsingTabs && nav.hasFocus()))shelf.filters.requestFocusFromTouch()}
        column.visibility=View.GONE
        sourceTitle.text=src.label+"   /   "+pathForCategory(node,selected)
        shelf.browse(src,page==3,selected,saved=target)
    }

    private fun vodLayout(enabled:Boolean) {
        val small = enabled && !full
        val detail=small && shelf.inDetail
        val pip=small && engine!=null
        if(small && vodTree!=null) {
            side.visibility=if(detail) View.GONE else View.VISIBLE
            sourceTitle.visibility=if(detail) View.GONE else View.VISIBLE
        }
        screen.translationZ=if(pip) dp(8).toFloat() else 0f
        shelf.previewSpace(pip)
        sourceTitle.setPadding(dp(12),0,dp(if(pip && !detail) 170 else 8),0)
        shelf.layoutParams=LinearLayout.LayoutParams(-1,0,1f).apply {
            topMargin=if(pip && detail) -dp(90) else 0
        }
        screen.getChildAt(0).visibility=if(engine==null) View.VISIBLE else View.GONE
        shelf.visibility = if (small) View.VISIBLE else View.GONE
        screen.visibility = if (small && engine == null) View.GONE else View.VISIBLE
        screen.layoutParams = if(pip) LinearLayout.LayoutParams(dp(if(detail) 160 else 128),dp(if(detail) 90 else 72)).apply { gravity=Gravity.END; if(!detail) topMargin=-dp(44) } else LinearLayout.LayoutParams(-1,if(small) dp(88) else 0,if(small) 0f else 1f)
        column.layoutParams = LinearLayout.LayoutParams(0,-1,if(small) 25f else 29f)
        preview.layoutParams = LinearLayout.LayoutParams(0,-1,if(small) 75f else 71f)
        caption.visibility = if (small || full) View.GONE else View.VISIBLE
        caption.gravity=Gravity.CENTER_VERTICAL
        caption.layoutParams = LinearLayout.LayoutParams(-1,dp(if(small) 28 else 38))
        preview.getChildAt(3).visibility = if (small || full) View.GONE else View.VISIBLE
    }

    private fun vodPage(src:Source, series:Boolean) {
        vodSource=src
        dates.checkIfDue(src)
        sourceTitle.text=(if(series) "剧集" else "电影")+"    /    "+src.label
        shelf.groups(src,series)?.let { installCategories(src,it); return }
        shelf.loading("正在加载分类…")
        vodLayout(true);chrome()
        fetch({ src.vodGroups(series) }) { groups ->
            shelf.remember(src,series,groups)
            installCategories(src,groups)
        }
    }
    private lateinit var drawer: ChannelDrawer
    private var liveRows = emptyList<IndexedValue<Entry>>()
    private var playingRow = -1
    private var full = false
    private var current: Entry? = null
    private var currentOwner = ""
    private var engine: ExoPlayer? = null
    private val audioModes = listOf("自动", "FFmpeg 优先", "仅系统")
    private val audioMode get() = prefs.getInt("audioMode", 0).coerceIn(audioModes.indices)
    private var audioDecoder = ""
    private var videoDecoder = ""
    private fun decoderInfo(): String {
        val p = engine ?: return "当前未播放"
        val a = p.audioFormat
        val v = p.videoFormat
        val sound = a?.let { "${it.sampleMimeType}  ${it.channelCount}ch  ${it.sampleRate} Hz" } ?: "未选中音轨"
        return "视频  ${v?.sampleMimeType.orEmpty()}  $videoDecoder\n音频  $sound  $audioDecoder"
    }
    private val codecTypes = java.util.concurrent.ConcurrentHashMap<String,String>()
    private val decodeChoices = arrayOf("自动","硬解优先","软解优先")
    private val decodeMode get() = prefs.getInt("vodDecode",0).coerceIn(decodeChoices.indices)
    private val transport by lazy {
        VodControls(this, { expand(false) }, ::chooseVideoDecoder, {
            val actual=codecTypes[videoDecoder] ?: videoDecoder
            decodeChoices[decodeMode] + if(actual.isBlank()) "" else " · $actual"
        }, { prefs.edit().putInt("vodVolume",it).apply() }).also{dock->
            dock.pickTrack=::pickTrack
            dock.sourceName={playingSource?.label?:"本地视频"}
            dock.seriesName={if(page==3)shelf.location()?.version?.title.orEmpty() else ""}
            dock.episodeAvailable={page==3 && shelf.inDetail}
            dock.episode={expand(false);shelf.enter()}
            dock.favorite={currentOwner.isNotEmpty() && vault.saved(currentOwner,true).any{it.url==current?.url}}
            dock.toggle={current?.let{e->if(currentOwner.isNotEmpty())notifyUser(if(vault.toggle(currentOwner,e))"已收藏" else "已移出收藏") else notifyUser("测试视频无法收藏")}}
            dock.stopPlayback={stop();chrome();if(page in 6..7)utilityLayout()}
        }
    }
    private fun pickTrack(text:Boolean) {
        val p=engine ?: return
        val type=if(text) androidx.media3.common.C.TRACK_TYPE_TEXT else androidx.media3.common.C.TRACK_TYPE_VIDEO
        val tracks=p.currentTracks.groups.filter{it.type==type}.flatMap{g->
            (0 until g.length).filter{g.isTrackSupported(it)}.map{g to it}
        }
        val labels=listOf(if(text)"关闭字幕" else "自动") + tracks.mapIndexed{n,(g,i)->
            val f=g.getTrackFormat(i)
            if(text) f.label ?: f.language ?: "字幕 "+(n+1)
            else (if(f.height>0) f.height.toString()+"p" else "视频 "+(n+1)) + if(f.bitrate>0)" · "+f.bitrate/1000+" kbps" else ""
        }
        val params=p.trackSelectionParameters
        val checked=tracks.indexOfFirst{(g,i)->params.overrides[g.mediaTrackGroup]?.trackIndices?.contains(i)==true || (text && g.isTrackSelected(i))}+1
        AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if(text)if(tracks.isEmpty())"当前视频无字幕" else "字幕" else "清晰度")
            .setSingleChoiceItems(labels.toTypedArray(),checked){dialog,n->
                dialog.dismiss()
                if(p===engine){
                    val b=params.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type,text && n==0)
                    if(n>0) tracks[n-1].let{(g,i)-> b.setOverrideForType(androidx.media3.common.TrackSelectionOverride(g.mediaTrackGroup,i))}
                    p.trackSelectionParameters=b.build()
                }
            }.show()
    }
    private data class ResumeState(val position:Long,val playing:Boolean,val speed:Float)
    private var playingSource:Source?=null
    private fun chooseVideoDecoder() {
        val p=engine ?: return
        val item=current ?: return
        val source=playingSource
        val token=session
        AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("视频解码  ·  "+videoDecoder.ifBlank { "准备中" })
            .setSingleChoiceItems(decodeChoices,decodeMode) { dialog, choice ->
                dialog.dismiss()
                if (token!=session || choice==decodeMode) return@setSingleChoiceItems
                if (!p.isCurrentMediaItemSeekable && p.currentPosition>0) {
                    notifyUser("当前片源无法定位，暂不能切换解码")
                    return@setSingleChoiceItems
                }
                prefs.edit().putInt("vodDecode",choice).apply()
                startPlayer(item,playingRow,source,false,currentOwner,
                    ResumeState(p.currentPosition,p.playWhenReady,p.playbackParameters.speed))
            }.setNegativeButton("取消",null).show()
    }
    private var sampledPlayback=false
    private var session = 0
    private var recovery:LiveRecovery?=null
    private val reconnectHint by lazy {
        text("",16).apply {
            visibility=View.GONE
            setPadding(dp(16),dp(9),dp(16),dp(9))
            background=box(0xe6101420.toInt())
            translationZ=dp(6).toFloat()
            screen.addView(this,FrameLayout.LayoutParams(-2,-2,Gravity.CENTER))
        }
    }
    private var firstFrame = false
    private lateinit var dashboard: Dashboard
    private var browsingTabs=false
    private val followMenu = Runnable {
        val target = buttons.indexOfFirst { it.hasFocus() }
        if (!full && target in 0..7 && target != page && !isDestroyed) open(target, stayOnMenu=true)
    }

    private fun enterSection(index:Int) {
        browsingTabs=false
        if(index==8){searchTitles(0);return}
        root.removeCallbacks(followMenu)
        if (index != page || index==7 && liveRows.isNotEmpty()) { open(index); return }
        when {
            collectionPage -> dashboard.enter()
            band.isShown -> band.enter()
            vodTree!=null -> if(shelf.inDetail)shelf.enter() else shelf.filters.requestFocus()
            sidePanel != null || vodTree!=null -> { nav.visibility=View.VISIBLE; side.focusList() }
            page in 2..3 && vodSource!=null -> shelf.filters.requestFocus()
            else -> list.requestFocus()
        }
    }
    private fun returnToMenu() {
        nav.visibility=View.VISIBLE
        browsingTabs=true
        buttons[page].requestFocus()
    }
    private val band by lazy { LiveRail(this) }
    private val scope by lazy {root.pill("全部片源  ﹀"){
        when(page){0,4,5->dashboard.pickScope();2,3->chooseVod();1->chooseLive();else->open(6)}
    }.apply{setPadding(px(10),0,px(10),0);setTextSize(0,px(19).toFloat())}}
    private val collectionPage get()=page==0 || page==4 || page==5
    private val wideLive get()=page==1 && !prefs.getBoolean("classicLive",false)
    private val guideButton by lazy {root.pill("节目指南"){browseGuide()}}
    private val channelSearch by lazy {root.pill("搜索频道"){searchTitles(1)}}
    private fun chrome(){
        channelSearch.visibility=if(page==1 && !wideLive && !full)View.VISIBLE else View.GONE
        guideButton.visibility=channelSearch.visibility
        if(::title.isInitialized)title.visibility=if(channelSearch.visibility==View.VISIBLE)View.GONE else View.VISIBLE
        val classic=page==1 && !wideLive && !full
        backdrop.background=if(page==1)GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xff25374e.toInt(),0xff121927.toInt(),0xff271f32.toInt())) else null
        column.background=if(classic)root.glass(0x14ffffff,26,0x30ffffff) else null
        guide.background=if(classic)root.glass(0x14ffffff,22,0x30ffffff) else null
        if(classic){
            sourceTitle.visibility=View.GONE
            preview.getChildAt(3).visibility=View.GONE
            column.layoutParams=LinearLayout.LayoutParams(0,-1,25f).apply{leftMargin=root.px(12);rightMargin=root.px(12)}
            preview.layoutParams=LinearLayout.LayoutParams(0,-1,75f)
        }
        val home=page==0
        val wide=wideLive && parentList.isNotEmpty()
        val vod=page in 2..3 && (vodTree!=null || vodSource!=null)
        val detail=vod && shelf.inDetail
        topBar.visibility=if(full||detail) View.GONE else View.VISIBLE
        if(page!=0)scope.text=when(page){2,3->vodSource?.label?:active?.label?:"全部片源";else->active?.label?:"全部片源"}
        band.visibility=if(wide&&!full)View.VISIBLE else View.GONE
        layout.layoutParams=if(!full&&home) LinearLayout.LayoutParams(-1,resources.displayMetrics.heightPixels).apply{topMargin=-root.px(112)} else LinearLayout.LayoutParams(-1,0,1f)
        layout.setPadding(0,0,0,0)
        if(full){screen.background=box(Color.BLACK,0);return}
        screen.background=box(0xff080c16.toInt(),14);screen.clipToOutline=true
        if(collectionPage || wide || vod){
            side.visibility=View.GONE;column.visibility=View.GONE
            caption.visibility=View.GONE;sourceTitle.visibility=View.GONE
            preview.getChildAt(3).visibility=View.GONE
            guide.visibility=View.GONE
            screen.translationZ=dp(8).toFloat()
            if(wide && (!firstFrame || engine?.playerError!=null)){screen.getChildAt(0).visibility=View.VISIBLE;screen.getChildAt(0).translationZ=dp(2).toFloat()}
            val compact=vod && !detail || page==5
            val w=if(wide)600 else 256
            val h=if(wide)338 else 144
            screen.visibility=if(wide||engine!=null && firstFrame && engine?.playerError==null)View.VISIBLE else View.GONE
            screen.layoutParams=LinearLayout.LayoutParams(root.px(w),root.px(h)).apply{
                gravity=Gravity.END;rightMargin=root.px(if(wide)72 else 52)
                topMargin=root.px(if(detail || home)128 else if(compact)0 else 16)
                bottomMargin=-height-topMargin
            }
            if(collectionPage)dashboard.layoutParams=LinearLayout.LayoutParams(-1,0,1f).apply{if(page==4 && screen.isShown)rightMargin=root.px(300)}
            if(vod){
                shelf.layoutParams=LinearLayout.LayoutParams(-1,0,1f)
                val edge=if(detail)0 else root.px(40)
                shelf.setPadding(edge,0,edge,0)
                val barHeight=root.px(if(engine!=null)162 else 110)
                if(shelf.filters.layoutParams.height!=barHeight)shelf.filters.layoutParams=shelf.filters.layoutParams.apply{height=barHeight}
                shelf.filters.setPadding(0,0,if(compact && engine!=null)root.px(288) else 0,0)
            }
        }else if(page in 4..7){
            layout.setPadding(root.px(100),root.px(30),root.px(100),root.px(18))
        }else if(classic)layout.setPadding(root.px(24),0,root.px(24),root.px(16)) else layout.setPadding(dp(16),dp(12),dp(16),dp(12))
    }
    private fun showBand(src:Source,chosen:Entry?=null){
        if(!wideLive || parentList.isEmpty() || full)return
        band.search={searchTitles(1)}
        band.pick={e->play(e,parentList.indexOf(e),src,true)}
        band.lookup={e,done->guide.nowAndNext(src,e,done)}
        band.favorite={e->notifyUser(if(vault.toggle(src.key,e))"已收藏" else "已取消收藏")}
        band.browse={e,epg->
            liveBrowser.show(src,parentList,e,e.group,epg,groupDelimiter(src),vault.saved(src.key,true).map{it.url}.toSet(),vault.saved(src.key,false),current?.url?.takeIf{engine?.playerError==null && firstFrame}.orEmpty()){chosen->
                if(liveBrowser.inGuide)tuneGuide(src,parentList,chosen) else play(chosen,parentList.indexOf(chosen),src)
            }
        }
        band.classic={prefs.edit().putBoolean("classicLive",true).apply();open(1)}
        band.changeSource={chooseLive()}
        band.refresh={open(1);livePage(src,true)}
        band.bind(src,parentList,vault.saved(src.key,true),vault.saved(src.key,false),chosen?.url?:current?.url,chosen?.group?:group)
        chrome()
        band.post{if(band.isShown && !(browsingTabs && nav.hasFocus()))band.enter()}
    }
    private fun libraryBar(src:Source,groups:List<Entry>,selected:Entry){
        val row=LinearLayout(this)
        val scroller=root.strip(row).apply{setPadding(px(10),0,px(10),0)}
        row.put(root.pill(if(page==3)"搜索剧集名称" else "搜索电影名称"){searchTitles()}.apply{gravity=Gravity.CENTER_VERTICAL},315,53)
        fun chip(name:String,action:()->Unit){row.put(root.pill(name,action).apply{maxWidth=px(145);setPadding(px(14),0,px(14),0);setTextSize(0,px(19).toFloat())},-2,50,11)}
        val category=VodCategories(this,src,groups,selected){shelf.browse(src,page==3,it,true)}.button(root)
        row.put(category,-2,53,16)
        chip("⇅  排序"){shelf.sortTitles()}
        chip("刷新目录"){shelf.refresh(src,page==3);open(page)}
        shelf.filters.removeAllViews();shelf.filters.addView(scroller,-1,-1)
    }


    private fun home(focusContent:Boolean=true) {
        column.visibility=View.GONE
        sourceTitle.visibility=View.GONE
        preview.getChildAt(3).visibility=View.GONE
        caption.visibility=View.GONE
        screen.visibility=if(engine==null) View.GONE else View.VISIBLE
        screen.layoutParams=LinearLayout.LayoutParams(dp(128),dp(72)).apply {gravity=Gravity.END}
        dashboard.layoutParams=LinearLayout.LayoutParams(-1,if(engine==null) 0 else resources.displayMetrics.heightPixels-dp(84),if(engine==null) 1f else 0f).apply {
            topMargin=if(engine==null) 0 else -dp(72)
        }
        dashboard.hasPreview=engine!=null
        dashboard.mode=page
        dashboard.toggle={card->
            val added=vault.toggle(card.source.key,card.entry)
            notifyUser(if(added)"已收藏" else "已移出收藏")
            if(page==4 || page==0)home()
        }
        val history=page==5
        val snapshot=available().distinctBy { it.key }
        val ticket=++revision
        request?.cancel(true)
        dashboard.loading();chrome()
        request=io.submit {
            val feed=Dashboard.collect(snapshot,vault,history)
            runOnUiThread {
                if(isDestroyed || full || !collectionPage || ticket!=revision) return@runOnUiThread
                dashboard.render(feed,focusContent && !screen.hasFocus(),{ target ->
                    open(target)
                },{ card ->
                    val source=available().find { it.key==card.source.key && it.raw==card.source.raw }
                    if(source==null) { notifyUser("片源已变更或过期");open(0) }
                    else {
                        val item=card.entry
                        if(item.live){
                            val ticket=++revision
                            catalogIo.execute{
                                val entry=catalogs.read(source)?.items?.firstOrNull{it.hasLine(item.url)}?:item
                                runOnUiThread{
                                    if(ticket==revision && !isDestroyed && !full){
                                        if(visibleChannels(source,listOf(entry)).isEmpty())notifyUser("分组已隐藏，可在片源中恢复")
                                        else {activate(source);play(entry,src=source)}
                                    }
                                }
                            }
                        }else play(item,src=source)
                    }
                })
            }
        }
    }
    private val backdrop by lazy { Backdrop(this) }
    private val menus = listOf("首页", "直播", "电影", "剧集", "收藏", "历史", "片源", "设置", "搜索")
    private val buttons = ArrayList<TextView>()
    private val presets = listOf("快速换台", "均衡", "稳定")
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun box(color: Int, radius: Int = 10) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radius).toFloat()
    }
    private fun text(s: String, size: Int, color: Int = Color.WHITE) = TextView(this).apply {
        text = s
        tvType(size)
        setTextColor(color)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun line(s: String, size: Int) = text(s, size).apply {
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        setPadding(dp(12), 0, dp(8), 0)
    }
    private fun stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun LinearLayout.add(v: View, w: Int, h: Int, weight: Float = 0f) {
        addView(v, LinearLayout.LayoutParams(w, h, weight))
    }
    private fun notifyUser(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        vault = Vault(this)
        sources = try { vault.load() } catch (_: Exception) {
            locked = true
            notifyUser("片源暂时无法解密，已保留原数据")
            emptyList()
        }
        val usable = available()
        active = usable.find { it.key == prefs.getString("active", "") } ?: usable.firstOrNull()
        root = FrameLayout(this)
        root.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(navy, Color.rgb(7, 8, 12)))
        setContentView(root)
        layout = LinearLayout(this).apply { setPadding(dp(16), dp(12), dp(16), dp(12)) }
        root.addView(backdrop,-1,-1)
        val surface = stack()
        root.addView(surface,-1,-1)
        topBar=LinearLayout(this).apply {
            gravity=Gravity.CENTER_VERTICAL
            setPadding(root.px(66),0,root.px(64),0)
        }
        topBar.translationZ=dp(12).toFloat();surface.add(topBar,-1,root.px(112))
        surface.add(layout,-1,0,1f)

        topBar.add(FlowMark(this),root.px(41),root.px(41))
        topBar.add(root.copyLine(" FlowTV",30,true),0,-1,1f)
        nav=LinearLayout(this).apply{
            background=glass(0x660b0e19,38)
            setPadding(dp(4),dp(4),dp(4),dp(4))
        }
        topBar.add(nav,root.px(826),root.px(66))
        menus.forEachIndexed { index,name ->
            val item=root.copyLine(name,21,true).apply {
                setPadding(0,0,0,0)
                gravity=Gravity.CENTER
                isFocusable=true
                id=View.generateViewId()
                setOnFocusChangeListener { _,focused ->
                    root.removeCallbacks(followMenu)
                    if(focused && !full && index in 0..7 && index!=page)root.postDelayed(followMenu,170)
                    styleMenu()
                    animate().scaleX(if(focused)1.04f else 1f).scaleY(if(focused)1.04f else 1f).setDuration(130).start()
                }
                setOnClickListener { enterSection(index) }
            }
            buttons.add(item)
            if(index==8) nav.addView(item,7,LinearLayout.LayoutParams(0,-1,1f)) else nav.add(item,0,-1,1f)
        }
        topBar.add(View(this),0,-1,.46f)
        topBar.add(scope,root.px(150),root.px(51))
        topBar.add(TextClock(this).apply{
            format12Hour="HH:mm";format24Hour="HH:mm"
            gravity=Gravity.END or Gravity.CENTER_VERTICAL;tvType(17);setTextColor(Color.WHITE)
        },root.px(76),-1)
        side = ChannelDrawer(this, true) {}
        layout.add(side, (resources.displayMetrics.widthPixels * .17f).toInt(), -1)
        column = stack().apply { setPadding(dp(8), 0, dp(9), 0) }
        layout.add(column, 0, -1, 29f)
        title = line("", 20)
        val heading=LinearLayout(this).apply{gravity=Gravity.CENTER_VERTICAL}
        heading.addView(title,LinearLayout.LayoutParams(0,-1,1f))
        listOf(guideButton,channelSearch).forEach{it.setPadding(0,0,0,0)}
        heading.addView(guideButton,LinearLayout.LayoutParams(0,root.px(50),1f))
        heading.addView(channelSearch,LinearLayout.LayoutParams(0,root.px(50),1f).apply{leftMargin=root.px(10)})
        column.add(heading,-1,dp(44))
        list = ListView(this).apply {
            id = View.generateViewId()
            divider = null
            dividerHeight = dp(3)
            selector = box(Color.TRANSPARENT)
            isVerticalScrollBarEnabled = false
            setOnFocusChangeListener { _, _ -> paintRows() }
            setOnItemSelectedListener(object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(p: AdapterView<*>?, v: View?, i: Int, id: Long) {
                    paintRows()
                    explain(i)
                    showGuide(i)

                }
                override fun onNothingSelected(p: AdapterView<*>?) = Unit
            })
        }
        list.viewTreeObserver.addOnPreDrawListener { if(list.isShown) paintRows(); true }
        column.add(list, -1, 0, 1f)
        hint = text("", 13, muted)
        column.add(hint, -1, dp(32))
        preview = object : LinearLayout(this) {
            init { orientation = VERTICAL }

            override fun onMeasure(widthSpec: Int, heightSpec: Int) {
                // Reserve a fitted picture before the first frame of the transition.
                // The guide takes the remaining height, including while loading.
                if (page == 1 && !full && guide.visibility != View.GONE &&
                    MeasureSpec.getMode(widthSpec) == MeasureSpec.EXACTLY &&
                    MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) {
                    val size = engine?.videoSize
                    val aspect = if (size != null && size.width > 0 && size.height > 0 &&
                        size.pixelWidthHeightRatio > 0f)
                        size.width * size.pixelWidthHeightRatio / size.height else 16f / 9f
                    val pictureHeight = (MeasureSpec.getSize(widthSpec) / aspect + .5f).toInt()
                    val fixed = caption.layoutParams.height
                    guide.layoutParams.height = maxOf(dp(140),
                        MeasureSpec.getSize(heightSpec) - fixed - pictureHeight)
                }
                super.onMeasure(widthSpec, heightSpec)
            }
        }
        layout.add(preview, 0, -1, 71f)
        sourceTitle = line("", 14).apply { setTextColor(muted) }
        preview.add(sourceTitle, -1, dp(44))
        screen = FrameLayout(this).apply { background = box(Color.rgb(5, 13, 25)) }
        preview.add(screen, -1, 0, 1f)

        screen.addView(text("▶\n\n选择节目后按确认播放", 17, muted).apply { gravity = Gravity.CENTER })
        video = PlayerView(this).apply {
            useController = false
            isFocusable = false
            visibility = View.GONE
            keepScreenOn = true
        }
        screen.addView(video)
        screen.followPlaybackBounds(preview, layout, video) { engine != null && firstFrame }
        screen.setOnFocusChangeListener { _,focused ->
            if(!focused) previewFromResults=false
            screen.foreground=if(focused) box(Color.TRANSPARENT,4).apply { setStroke(dp(3),mint) } else null
            if(focused) {
                root.removeCallbacks(followMenu)
                side.removeCallbacks(loadGroup)
            }
        }
        screen.setOnClickListener { if(engine!=null && !full) selectPreview() }
        screen.isFocusable=false
        caption = text("", 15, mint).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
        preview.add(caption, -1, dp(31))
        preview.add(text("方向键浏览    确认播放    返回上一级", 12, muted), -1, dp(30))
        guide = GuideView(this).apply {
            visibility = View.GONE
            setOnTouchListener{_,event->
                if(event.action==MotionEvent.ACTION_UP){
                    val item=guide.hit(event.y)
                    if(item==null)browseGuide() else active?.let{tuneGuide(it,parentList,item)}
                }
                true
            }
        }
        preview.add(guide, -1, dp(136))
        shelf=VodShelf(this,io,
            { item -> vodSource?.let { play(item,src=it) } },
            { item -> notifyUser(if (vault.toggle(vodSource?.key.orEmpty(),item)) "已收藏" else "已取消收藏") },
            { item -> vault.position(vodSource?.key.orEmpty(),item) },
            { shelf.filters.requestFocus() },
            { item -> vault.completed(vodSource?.key.orEmpty(),item) },
            { current?.url },
            { item -> vault.saved(vodSource?.key.orEmpty(),true).any { it.url==item.url } },
            { vodLayout(true);chrome() })
        shelf.restart={item->vodSource?.let{src->
            vault.savePosition(src.key,item,0)
            if(engine!=null && current?.url==item.url){engine?.seekTo(0);engine?.play();expand(true)}else play(item,src=src)
        }}
        shelf.backdrop=backdrop
        shelf.pageInfo={ info -> if(page in 2..3 && !full) sourceTitle.text=info+"  ·  "+vodSource?.label.orEmpty() }
        preview.add(shelf,-1,0,1f)
        dashboard = Dashboard(this).also {it.backdrop=backdrop}
        dashboard.scopeButton=scope
        preview.add(dashboard,-1,0,1f)
        preview.add(band,-1,0,1f)
        artwork=ImageView(this).apply { scaleType=ImageView.ScaleType.FIT_CENTER; visibility=View.GONE }
        preview.add(artwork,-1,0,1f)
        drawer = ChannelDrawer(this) { browserTicket++; overlayPanel = null; catalogItems = emptyList(); browsing = null }
        root.addView(liveControls,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        root.addView(liveBrowser)
        root.addView(transport, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        root.addView(drawer, FrameLayout.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.28f).toInt(), -1, Gravity.LEFT))
        open(0)
        manager.start()
        if(prefs.getBoolean("lanEnabled",true)) startLan()
        if (!locked && applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            java.io.File(cacheDir, "desktop-sources.pipe").exists()) {
            locked = true
            val prior = sources
            io.execute {
                val merged = importDesktopSources(cacheDir, vault, prior)
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    locked = false
                    sources = merged
                    if (active == null) selectAvailable()
                    sourceTitle.text = active?.label ?: if (sources.isEmpty()) "尚未添加片源" else "暂无可用片源"
                    if (page == 6 || (active != null && prior.isEmpty() && page in 1..3)) open(page)
                    if (merged.size > prior.size) notifyUser("已从电脑添加 " + (merged.size - prior.size) + " 个片源")
                }
            }
        }
    }

    private var restoreTicket = 0
    private var startedOnce = false
    private var resumeOnReturn = false
    private fun restoreLive() {
        if (locked || !prefs.getBoolean("autoLive",true)) return
        val src = sources.find { it.key == prefs.getString("lastLiveSource",null) }
            ?: if (!prefs.contains("lastLiveSource")) active else null
        if (src == null || dates.expired(src)) return
        dates.checkIfDue(src)
        val ticket = ++restoreTicket
        catalogIo.execute {
            val last = runCatching { vault.lastLive(src.key) }.getOrNull() ?: return@execute
            val snapshot = catalogs.read(src)
            val all = visibleChannels(src,snapshot?.items.orEmpty())
            val stored = prefs.getString("lastLiveGroup",null) ?: prefs.getString(src.key+".group",null)
            val match = all.firstOrNull { it.hasLine(last.url) && it.group == stored }
                ?: all.firstOrNull { it.hasLine(last.url) }
            if(match==null && !prefs.getStringSet(src.key+".hiddenLive",null).isNullOrEmpty())return@execute
            val item = match ?: last
            if (!src.http && item.url.startsWith("http:",true)) return@execute
            runOnUiThread {
                if (isDestroyed || isFinishing || ticket != restoreTicket || engine != null || dates.expired(src) || src !in sources) return@runOnUiThread
                activate(src)
                dashboard.visibility=View.GONE
                column.visibility=View.VISIBLE
                sourceTitle.visibility=View.VISIBLE
                vodLayout(false)
                page = 1
                styleMenu()
                val chosen = if (stored == "") "" else item.group
                val available = if (match == null) listOf(item) else all
                val position = if (chosen.isEmpty()) available.indexOf(item)
                    else available.asSequence().filter { it.group == chosen }.indexOf(item)
                installTree(src,available,chosen,position=position)
                play(item,position)
            }
        }
    }

    private lateinit var guide: GuideView
    private var guideItems = emptyList<Entry>()
    private fun showGuide(position:Int = list.selectedItemPosition) {
        val src = active
        if (wideLive || page != 1 || full || guideItems.isEmpty() || src == null || sidePanel == null) {
            guide.visibility = if (page == 1 && !full && side.visibility == View.INVISIBLE) View.INVISIBLE else View.GONE
            guide.clear()
            return
        }
        sourceTitle.visibility=View.GONE
        preview.getChildAt(3).visibility=View.GONE
        guide.visibility = View.VISIBLE
        val at=if(position>=0)position else guideItems.indexOfFirst{it.url==current?.url}.coerceAtLeast(0)
        guide.bind(src,guideItems,at)
    }

    private fun styleMenu() {
        buttons.forEachIndexed { index, item ->
            item.isSelected = item.hasFocus()
            item.background = box(when {item.hasFocus()->Color.WHITE;index==page->0x31ffffff;else->Color.TRANSPARENT},24)
            item.setTextColor(if (item.hasFocus()) navy else if(index==page) Color.WHITE else TvStyle.secondary)
            item.compoundDrawablesRelative[0]?.setTint(item.currentTextColor)
        }
    }
    private fun paintRows() {
        for (i in 0 until list.childCount) {
            val row = list.getChildAt(i)
            val label = row as? TextView ?: (row as? LinearLayout)?.getChildAt(1) as? TextView ?: continue
            val focused = list.hasFocus() && i + list.firstVisiblePosition == list.selectedItemPosition
            if(row.isActivated==focused) continue
            row.isActivated=focused
            row.background = box(if (focused) mint else if(page==1)0x11ffffff else panel)
            label.setTextColor(if (focused) navy else Color.WHITE)
        }
    }
    private fun rows(labels: List<String>, position: Int = 0, subtitle: ((Int) -> String?)? = null, stations: List<Entry>? = null, action: (Int) -> Unit) {
        liveRows = emptyList()
        val owner=active
        val focus = !screen.hasFocus() && !side.hasFocus() && (list.hasFocus() || !nav.hasFocus())
        list.nextFocusLeftId = buttons[page].id
        buttons.forEach { it.nextFocusRightId = list.id }
        list.onItemLongClickListener = null
        list.isLongClickable = false
        list.adapter = object : BaseAdapter() {
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position:Int)=if(stations?.getOrNull(position)?.live==true) 1 else 0
            override fun getCount() = labels.size
            override fun getItem(i: Int) = labels[i]
            override fun getItemId(i: Int) = i.toLong()
            override fun getView(i: Int, old: View?, parent: ViewGroup): View {
                val logo=getItemViewType(i)==1
                val row = old ?: if(logo) LinearLayout(this@MainActivity).apply {
                    gravity=Gravity.CENTER_VERTICAL
                    addView(StationLogo(context),LinearLayout.LayoutParams(dp(32),dp(25)).apply {leftMargin=dp(6)})
                    addView(line("",15).apply {setPadding(dp(7),0,dp(5),0)},LinearLayout.LayoutParams(0,-1,1f))
                } else line("",15)
                val label=if(row is LinearLayout) {
                    (row.getChildAt(0) as StationLogo).bind(stations!![i],owner,stationArt)
                    row.getChildAt(1) as TextView
                } else row as TextView
                val extra = subtitle?.invoke(i)
                row.layoutParams=AbsListView.LayoutParams(-1,dp(if(page in 6..7) 52 else if(extra==null) 37 else 48))
                if (extra == null) label.text = labels[i]
                else label.sourceLine(labels[i],extra,parent.width-dp(if(logo) 52 else 25))
                val selected = list.hasFocus() && i == list.selectedItemPosition
                row.isActivated=selected
                row.background = box(if (selected) mint else if(page==1)0x11ffffff else panel)
                label.setTextColor(if (selected) navy else Color.WHITE)
                return row
            }
        }
        list.setOnItemClickListener { _, _, index, _ ->
            if(page==1 && index in guideItems.indices){list.requestFocusFromTouch();list.setSelection(index);showGuide(index)}
            action(index)
        }
        if (focus && !full) list.requestFocus()
        list.setSelection(position.coerceIn(0, maxOf(0, labels.lastIndex)))
        list.post { paintRows() }
    }

    private fun open(index: Int, stayOnMenu:Boolean=false, restore:PlaybackMenu?=null,hit:Found?=null) {
        browsingTabs=stayOnMenu
        found=hit
        layout.layoutDirection=View.LAYOUT_DIRECTION_LTR
        artwork.visibility=View.GONE
        savedItems=emptyList()
        restored=false
        root.removeCallbacks(followMenu)
        selectAvailable()
        dates.checkIfDue(active)
        revision++
        request?.cancel(true)
        side.removeCallbacks(loadGroup)
        vodSource=null
        vodGroups=emptyList()
        vodNodes=emptyList()
        vodFocus=null
        vodTree=null
        byPath=emptyMap()
        shelf.clear()
        vodLayout(false)
        dashboard.visibility=View.GONE
        column.visibility=View.VISIBLE
        sourceTitle.visibility=View.VISIBLE
        managedSources=emptyList()
        page = index
        sourceTitle.background=null;sourceTitle.layoutParams=LinearLayout.LayoutParams(-1,dp(44));sourceTitle.gravity=Gravity.CENTER_VERTICAL;sourceTitle.tvType(14)
        (preview.getChildAt(3) as TextView).gravity=Gravity.CENTER_VERTICAL
        band.visibility=View.GONE;parentList=emptyList();chrome()
        backdrop.reset()
        updateWebPanel()
        guideItems = emptyList()
        side.hide()
        sidePanel = null
        showGuide()
        nav.visibility = View.VISIBLE
        parentList = emptyList()
        group = null
        title.text = menus[index]
        hint.text = ""
        sourceTitle.text = active?.label ?: if (sources.isEmpty()) "尚未添加片源" else "暂无可用片源"
        styleMenu()
        buttons[page].requestFocus()
        if(restore!=null && !collectionPage) {
            when(index) {
                1 -> {
                    installTree(active!!,restore.items,restore.group,position=restore.row)
                    nav.visibility=View.VISIBLE
                    playingRow=restore.row
                }
                2,3 -> installCategories(available().first { it.key==currentOwner },restore.items,restore.location)
                else -> {
                    savedList(index==4)
                    val row=vault.saved(currentOwner,index==4).indexOfFirst { it.url==current?.url }
                    if(row>=0) list.setSelection(row)
                }
            }
            utilityLayout()
            return
        }
        when (index) {
            0 -> home(!stayOnMenu)
            in 1..3 -> {
                val src = if (index==1) active else hit?.source ?: available().firstOrNull {
                    it.xtream && it.key==prefs.getString("vodOwner",null)
                } ?: active?.takeIf { it.xtream }
                if (src == null) {
                    if (index!=1 && available().any { it.xtream }) {
                        hint.text="选择点播账号，不改变直播源"
                        rows(listOf("选择点播片源")) { chooseVod() }
                    } else {
                        hint.text = if (index==1) "请前往片源管理查看账号" else "电影与剧集需要 Xtream 片源"
                        rows(listOf("前往片源管理")) { open(6) }
                    }
                } else if (index == 1) livePage(src) else vodPage(src,index==3)
            }
            4, 5 -> home(!stayOnMenu)
            6 -> manage()
            7 -> {
                val mode = prefs.getInt("buffer", 1)
                hint.text = "缓冲和音频设置在下次播放时生效"
                val options=listOf("缓冲模式  ·  " + presets[mode], "音频解码  ·  ${audioModes[audioMode]}", "旧版媒体库", "停止当前播放", "流光 TV 0.12.0", "本地换台测试", "启动自动播放上次直播  ·  " + if (prefs.getBoolean("autoLive",true)) "开" else "关","本地播放测试  ·  720p","直播 User-Agent  ·  "+LiveAgents.label(prefs))
                val names=options+listOf("视频解码   ·   "+decodeChoices[decodeMode],"播放音量   ·   "+prefs.getInt("vodVolume",100)+"%","直播布局   ·   "+if(prefs.getBoolean("classicLive",false))"三栏预览" else "横向频道")
                val marks=listOf("▷","▣","◁","◀","◷","▤","≡","□","◇","ⓘ","⇄","▷")
                rows(settingsOrder.mapIndexed { i,k -> marks[i]+"     "+names[k] }) {
                    when (settingsOrder[it]) {
                        9,10,11 -> {val k=settingsOrder[it];val edit=prefs.edit();when(k){9->edit.putInt("vodDecode",(decodeMode+1)%decodeChoices.size);10->{val v=(prefs.getInt("vodVolume",100)+10)%110;edit.putInt("vodVolume",v);engine?.volume=v/100f};else->edit.putBoolean("classicLive",!prefs.getBoolean("classicLive",false))};edit.apply();open(7);list.setSelection(it)}
                        8 -> AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
                            .setTitle("Xtream 直播 User-Agent")
                            .setSingleChoiceItems((listOf("自动 · 401 时依次重试")+LiveAgents.names).toTypedArray(),LiveAgents.mode(prefs)+1) { dialog,i ->
                                dialog.dismiss()
                                prefs.edit().putInt(LiveAgents.setting,i-1).apply()
                                open(7)
                                list.setSelection(settingsOrder.indexOf(8))
                            }.show()
                        0 -> {
                            prefs.edit().putInt("buffer", (mode + 1) % presets.size).apply()
                            open(7)
                        }
                        1 -> {
                            prefs.edit().putInt("audioMode", (audioMode + 1) % audioModes.size).apply()
                            open(7)
                            list.setSelection(settingsOrder.indexOf(1))
                            notifyUser("音频解码  ·  ${audioModes[audioMode]}，下次播放生效")
                        }
                        2 -> {
                            stop()
                            startActivity(Intent(this, LegacyActivity::class.java))
                        }
                        3 -> { stop();utilityLayout() }
                        4 -> notifyUser("流光 TV 0.12.0 · Android TV 测试版")
                        7 -> play(Entry("流光 TV  ·  本地测试","asset:///test.webm"))
                        6 -> {
                            prefs.edit().putBoolean("autoLive", !prefs.getBoolean("autoLive",true)).apply()
                            open(7)
                            list.setSelection(settingsOrder.indexOf(6))
                        }
                        5 -> {
                            title.text = "本地换台测试"
                            display(List(15) { n ->
                                Entry("测试频道 " + (n+1), "asset:///test.webm?channel=" + n, group=listOf("综合","体育","纪录片")[n/5],live = true)
                            })
                        }
                    }
                }
            }
        }
        utilityLayout()
        if(!stayOnMenu && index in 6..7 && !full)list.post{if(page==index && !full){list.requestFocusFromTouch();if(list.selectedItemPosition<0)list.setSelection(0)}}
        if (!stayOnMenu && index!=0 && list.count > 0 && !full) list.requestFocus()
    }

    private fun fetch(load: () -> List<Entry>, done: (List<Entry>) -> Unit) {
        val ticket = ++revision
        request?.cancel(true)
        hint.text = "正在读取目录，可切换栏目"
        rows(listOf("返回")) { back() }
        request = io.submit {
            val result = runCatching { load() }
            runOnUiThread {
                if (ticket != revision || isDestroyed) return@runOnUiThread
                val items = result.getOrNull()
                if (items.isNullOrEmpty()) {
                    hint.text = if (items == null) "读取失败，请检查网络、账号或协议" else "该目录暂无节目"
                    rows(listOf("重新加载", "切换片源")) { if (it == 0) fetch(load, done) else chooseVod() }
                } else {
                    hint.text = ""
                    done(items)
                }
            }
        }
    }

    private enum class Level { SOURCES, GROUPS, CHANNELS }
    private var level = Level.CHANNELS
    private var browsing: Source? = null
    private var catalogItems = emptyList<Entry>()
    private var browsingGroup = ""
    private var browserTicket = 0
    private val catalogs by lazy { LiveCatalog(applicationContext, vault) }
    private val catalogIo = Executors.newSingleThreadExecutor()
    private val summaries = mutableMapOf<String, String>()
    private var catalogJob: Future<*>? = null

    private fun loadLive(src: Source, force: Boolean, valid: () -> Boolean,
                         ready: (List<Entry>?, String) -> Unit) {
        catalogJob?.cancel(true)
        catalogJob = catalogIo.submit {
            fun send(data: LiveCatalog.Snapshot?, note: String) {
                val shown=data?.items?.let{visibleChannels(src,it)}
                runOnUiThread { if (!isDestroyed && valid()) {
                    summaries[src.key] = if (shown == null) "读取失败" else shown.size.toString() + " 频道"
                    ready(shown, note)
                } }
            }
            val cached = catalogs.read(src)
            if (Thread.currentThread().isInterrupted) return@submit
            if (cached != null && !force) {
                send(cached, if (cached.expired) "本地目录 · 后台更新中" else "本地目录")
                if (!cached.expired) return@submit
            }
            val fresh = runCatching { catalogs.refresh(src) }.getOrNull()
            if (Thread.currentThread().isInterrupted) return@submit
            send(fresh ?: cached, when {
                fresh != null -> "已更新"
                cached != null -> "更新失败 · 使用本地目录"
                else -> "读取失败"
            })
        }
    }

    private fun livePage(src: Source, force: Boolean = false) {
        val ticket = ++revision
        val prior = group ?: prefs.getString(src.key+".group","")
        side.hide()
        sidePanel = null
        guideItems = emptyList()
        showGuide()
        group = null
        nav.visibility = View.VISIBLE
        // Reserve the final live grid while the catalog loads. The preview
        // must never animate to the larger empty loading layout.
        if (!full && engine != null) {
            side.visibility = View.INVISIBLE
            guide.visibility = View.INVISIBLE
        }
        hint.text = "正在读取直播目录"
        rows(listOf("返回")) { open(0) }
        loadLive(src, force, { ticket == revision && page == 1 && !full }) { items, note ->
            hint.text = note
            if(items!=null && items.isEmpty()){
                side.hide();guide.visibility=View.GONE;rows(listOf("管理隐藏分组")){hiddenGroups(src)}
            }else if (items == null) {
                side.hide()
                guide.visibility = View.GONE
                rows(listOf("重新加载", "切换片源")) { if (it == 0) livePage(src,true) else chooseLive() }
            }
            else if (sidePanel == null || side.hasFocus() && side.focusIndex == 1) {
                installTree(src,items,prior,note)
            } else hint.text = note + " · 重新进入直播查看"
        }
    }

    private fun sourceMenu(focusKey:String? = browsing?.key) {
        overlayPanel = null
        browserTicket++
        level = Level.SOURCES
        sources.filter(dates::expired).forEach(dates::checkIfDue)
        val choices = available()
        menuSources = choices
        val selected = choices.indexOfFirst { it.key == focusKey }
        val playing = choices.indexOfFirst { it.key == currentOwner }
        if (choices.isEmpty()) {
            drawer.hide()
            notifyUser("暂无可用片源，请前往片源管理")
            return
        }
        drawer.show(choices.map {
            val kind = if (it.xtream) "Xtream" else "M3U"
            val label = if (it.label.startsWith(kind)) it.label else it.label + "  ·  " + kind
            label + (summaries[it.key]?.let { count -> "  ·  " + count } ?: "")
        },
            "播放源", "直播  /  选择账号", "确定或 → 浏览分组     返回关闭", playing, selected,
            subtitle = { expiryLine(choices.getOrNull(it)) }) { i ->
            val src = choices[i]
            if (dates.expired(src)) { sourceMenu(); return@show }
            if (src.key == active?.key && page == 1 && parentList.isNotEmpty()) {
                browsing = src
                catalogItems = parentList
                browsingGroup = group.orEmpty()
                groupMenu()
            } else browse(src)
        }
    }

    private fun browse(src: Source, force: Boolean = false) {
        overlayPanel = null
        val ticket = ++browserTicket
        browsing = src
        level = Level.GROUPS
        browsingGroup = prefs.getString(src.key+".group","").orEmpty()
        drawer.show(listOf("正在读取目录…"), "直播分组", src.label, "← 片源     返回关闭", loading = true) {}
        loadLive(src, force, { ticket == browserTicket && full && level == Level.GROUPS }) { items, note ->
            if (items == null) {
                drawer.show(listOf("读取失败 · 确定重试"), "直播分组", src.label, "← 片源     返回关闭") { browse(src,true) }
            } else {
                catalogItems = items
                groupMenu(note)
            }
        }
    }

    private val expansions = mutableMapOf<String, MutableSet<String>>()
    private lateinit var side: ChannelDrawer
    private var sidePanel: TreePanel? = null
    private var overlayPanel: TreePanel? = null

    private fun visibleChannels(src:Source,items:List<Entry>):List<Entry>{
        val hidden=prefs.getStringSet(src.key+".hiddenLive",null).orEmpty()
        return if(hidden.isEmpty())items else items.filterNot{it.group in hidden}
    }

    private fun hiddenGroups(src:Source){
        val ticket=revision
        notifyUser("正在读取直播分组…")
        catalogIo.execute{
            val entries=runCatching{(catalogs.read(src)?:catalogs.refresh(src)).items}.getOrNull()
            val counts=entries.orEmpty().groupingBy{it.group}.eachCount()
            runOnUiThread{
                if(isDestroyed || revision!=ticket || src !in sources)return@runOnUiThread
                if(counts.isEmpty()){notifyUser("暂无分组，请刷新直播目录后重试");return@runOnUiThread}
                val key=src.key+".hiddenLive"
                val hidden=prefs.getStringSet(key,null).orEmpty().toMutableSet()
                val delimiter=groupDelimiter(src)
                val groups=counts.keys
                val expanded=mutableSetOf<String>()
                val tree=GroupTree(counts,delimiter,expanded)
                fun rows()=tree.visible().drop(1).dropLast(1)
                var visible=rows()
                fun leaves(n:GroupTree.Node):List<String> =
                    n.raw?.let{listOf(it)} ?: n.children.values.flatMap{leaves(it)}
                val members=visible.flatMap{n->
                    fun collect(node:GroupTree.Node):List<Pair<GroupTree.Node,List<String>>> =
                        listOf(node to leaves(node))+node.children.values.flatMap{collect(it)}
                    collect(n)
                }.toMap()
                val list=ListView(this)
                fun redraw(node:GroupTree.Node?=null){
                    val offset=list.getChildAt(visible.indexOf(node)-list.firstVisiblePosition)?.top
                    visible=rows()
                    (list.adapter as BaseAdapter).notifyDataSetChanged()
                    if(node!=null)list.setSelectionFromTop(visible.indexOf(node),offset?:list.height/3)
                }
                fun toggle(n:GroupTree.Node){
                    val ids=members.getValue(n)
                    if(ids.all{it in hidden})hidden.removeAll(ids.toSet()) else hidden.addAll(ids)
                    redraw(n)
                }
                val unit=this@MainActivity.resources.displayMetrics.density
                list.adapter=object:BaseAdapter(){
                    override fun getCount()=visible.size
                    override fun getItem(i:Int)=visible[i]
                    override fun getItemId(i:Int)=i.toLong()
                    override fun getView(i:Int,recycled:View?,parent:ViewGroup):View{
                        val n=visible[i]
                        val ids=members.getValue(n)
                        val total=ids.count{it in hidden}
                        val mark=when(total){0->"□";ids.size->"☑";else->"⊟"}
                        val branch=n.children.isNotEmpty()
                        val row=LinearLayout(parent.context)
                        row.setPadding(((12+14*(n.depth-1).coerceIn(0,5))*unit).toInt(),0,(12*unit).toInt(),0)
                        fun cell(label:String,weight:Float,width:Int,action:()->Unit){
                            val t=TextView(parent.context)
                            t.text=label
                            t.textSize=17f
                            t.gravity=if(weight>0)Gravity.CENTER_VERTICAL else Gravity.CENTER
                            t.setSingleLine()
                            t.ellipsize=TextUtils.TruncateAt.END
                            t.setOnClickListener{action()}
                            t.isFocusable=false
                            row.addView(t,LinearLayout.LayoutParams((width*unit).toInt(),(48*unit).toInt(),weight))
                        }
                        cell(mark,0f,48){toggle(n)}
                        fun open(){if(branch)redraw(tree.enter(n,false)) else toggle(n)}
                        cell(n.name+"   ·   "+n.count,1f,0){open()}
                        if(branch){
                            cell("$total/"+ids.size,0f,92){toggle(n)}
                            cell(if(n.key in expanded)"▾" else "▸",0f,48){open()}
                        }
                        return row
                    }
                }
                list.setOnItemClickListener{_,_,i,_->toggle(visible[i])}
                list.setOnKeyListener{_,code,event->
                    val n=visible.getOrNull(list.selectedItemPosition)
                    if(n==null || event.action!=KeyEvent.ACTION_DOWN)false
                    else when(code){
                        KeyEvent.KEYCODE_DPAD_RIGHT->if(n.children.isEmpty())false else {redraw(tree.enter(n,true));true}
                        KeyEvent.KEYCODE_DPAD_LEFT->tree.up(n)?.let{redraw(it);true}?:false
                        KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_DPAD_CENTER->{
                            if(event.repeatCount==0)toggle(n)
                            true
                        }
                        else->false
                    }
                }
                val dialog=AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
                    .setTitle("隐藏直播分组 · 确定勾选，左右展开收起")
                    .setView(list)
                    .setNeutralButton("全部显示",null).setNegativeButton("取消",null)
                    .setPositiveButton("保存",null).create()
                dialog.setOnShowListener{
                    list.requestFocus()
                    dialog.getButton(-3).setOnClickListener{
                        hidden.clear()
                        redraw()
                    }
                    dialog.getButton(-1).setOnClickListener{
                        if(groups.all{it in hidden}){notifyUser("请至少保留一个可见分组");return@setOnClickListener}
                        val edit=prefs.edit().putStringSet(key,hidden.toSet())
                        if(prefs.getString(src.key+".group","") in hidden)edit.remove(src.key+".group")
                        edit.apply()
                        if(active?.key==src.key){parentList=emptyList();group=null}
                        if(browsing?.key==src.key)catalogItems=emptyList()
                        if(currentOwner==src.key && current?.live==true && current?.group in hidden)stop()
                        summaries.remove(src.key)
                        dialog.dismiss()
                        notifyUser("已隐藏 "+groups.count{it in hidden}+" 个直播分组")
                    }
                }
                dialog.show()
            }
        }
    }

    private fun groupDelimiter(src: Source) =
        prefs.getString(src.key+".delimiter", "auto").orEmpty()

    private fun chooseLive(){
        val choices=available()
        if(choices.isEmpty()){notifyUser("暂无可用直播源");return}
        val labels=choices.map { source ->
            val kind=if(source.xtream) "Xtream" else "M3U"
            (if(source.key==currentOwner && current?.live==true) "▶  " else "")+
                source.label+(if(source.label.startsWith(kind)) "" else "  ·  "+kind)
        }
        AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle("切换直播源")
            .setSingleChoiceItems(labels.toTypedArray(),choices.indexOfFirst {it.key==active?.key}) { dialog,i ->
                dialog.dismiss()
                val source=choices[i]
                if(source !in available() || page!=1 || full) return@setSingleChoiceItems
                if(source.key!=active?.key || sidePanel==null){
                    activate(source)
                    group=null
                    open(1)
                }
            }.show()
    }
    private inner class TreePanel(val src: Source, val items: List<Entry>, val overlay: Boolean) {
        private val changeSource=GroupTree.Node("切换直播源",null,"直播源")
        val tree = GroupTree(items.groupingBy { it.group }.eachCount(), groupDelimiter(src),
            expansions.getOrPut(src.key) { mutableSetOf() })
        val view = if (overlay) drawer else side
        private var nodes = emptyList<GroupTree.Node>()
        private var note = ""
        fun show(raw: String?, status: String = "") {
            note = status
            render(tree.reveal(raw))
        }
        private fun render(node: GroupTree.Node) {
            nodes = tree.visible().toMutableList().apply { add(0,changeSource) }
            val playing = if (src.key == currentOwner && current?.live == true)
                nodes.indexOf(tree.leaf(current?.group)) else -1
            fun path(n: GroupTree.Node) = if (n.raw == "" && note.isNotBlank()) note else n.path
            view.show(nodes.map {if(it===changeSource) "⇄  切换直播源" else tree.label(it)}, "直播分组", path(node),
                if (overlay) "← 上级    → 进入    确定展开" else "← 上级    → 进入",
                playing, nodes.indexOf(node), onFocus = { index ->
                    val focused = nodes[index]
                    view.path(path(focused))
                    if (!overlay && side.hasFocus() && !full && focused.raw != null && group != focused.raw) {
                        group = focused.raw
                        entries()
                    }
                }) { select(it, false) }
        }
        fun right() = select(view.focusIndex, true)
        fun up(): Boolean {
            val node = nodes.getOrNull(view.focusIndex) ?: return false
            val next = tree.up(node) ?: return false
            render(next)
            return true
        }
        private fun select(index:Int, right:Boolean) {
            val node = nodes.getOrNull(index) ?: return
            val raw = node.raw
            when {
                node === changeSource -> if(overlay) sourceMenu(src.key) else chooseLive()
                node === tree.refresh -> if (overlay) browse(src,true) else livePage(src,true)
                raw == null -> render(tree.enter(node,right))
                overlay -> {
                    browsingGroup = raw
                    channelMenu(if (raw.isEmpty()) items else items.filter { it.group == raw },src)
                }
                else -> {
                    if (group != raw) { group = raw; entries() }
                    list.requestFocus()
                }
            }
        }
    }

    private fun installTree(src: Source, items: List<Entry>, raw: String?, note: String = "", position: Int = -1) {
        val panel = TreePanel(src, items, false)
        sidePanel = panel
        parentList = items
        group = panel.tree.leaf(raw).raw
        val keepMenu = nav.hasFocus() && !full
        if (!keepMenu) nav.visibility=View.VISIBLE
        if(wideLive && items.isNotEmpty()){liveRows=items.withIndex().toList();showBand(src,items.getOrNull(position));return}
        if (!full) panel.show(group, note)
        entries(position)
        if (!full && !keepMenu && !screen.hasFocus()) side.focusList()
    }

    private fun groupMenu(note: String = "") {
        val src = browsing ?: return
        level = Level.GROUPS
        val panel = TreePanel(src,catalogItems,true)
        overlayPanel = panel
        panel.show(browsingGroup,note)
    }

    private fun chooseDelimiter(src: Source) {
        val values = listOf("auto","","|","/","›",">","-","：")
        val labels = arrayOf("自动识别  |  ›  >","保留原名","竖线  |","斜线  /","箭头  ›","大于号  >","短横线  -","冒号  ：")
        AlertDialog.Builder(this).setTitle("分组名称分隔符 · 仅用于平铺分类")
            .setSingleChoiceItems(labels,values.indexOf(groupDelimiter(src))) { dialog,i ->
                prefs.edit().putString(src.key+".delimiter",values[i]).apply()
                expansions.remove(src.key)
                dialog.dismiss()
                notifyUser("下次进入直播时生效")
            }.setNegativeButton("取消",null).show()
    }

    private fun channelMenu(items: List<Entry>, src: Source?) {
        level = Level.CHANNELS
        val marked = if (src == null || src.key == currentOwner) items.indexOfFirst { it.url == current?.url } else -1
        val last = src?.let { prefs.getString(it.key+".last."+digest(browsingGroup),null) }
        val savedIndex = src?.let { prefs.getInt(it.key+".row."+digest(browsingGroup),-1) } ?: -1
        val focus = when {
            marked >= 0 || last == null -> marked
            savedIndex in items.indices && digest(items[savedIndex].url) == last -> savedIndex
            else -> -1
        }
        val all = catalogItems
        val name = browsingGroup
        val node = (overlayPanel ?: sidePanel)?.tree?.leaf(name)
        drawer.show(items.map { it.title }, if (src == null) title.text.toString() else node?.name ?: "全部频道",
            if (src == null) title.text.toString() else src.label + "  /  " + node?.path.orEmpty(),
            "← 分组     确定换台     返回关闭", marked, focus, logo={ view,i -> view.bind(items[i],src ?: active,stationArt) }) { i ->
            val item = items[i]
            drawer.hide()
            if (src == null) {
                play(item,liveRows[i].index)
            } else {
                play(item, i, src) { allowed ->
                    activate(allowed)
                    page = 1
                    sourceTitle.text = allowed.label
                    styleMenu()
                    installTree(allowed,all,name,position=i)
                }
            }
        }
    }

    private val liveControls by lazy {
        stack().apply{
            visibility=View.GONE
            clipChildren=false
            setPadding(px(74),px(160),px(60),px(52))
            background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0,0xb907080e.toInt(),0xfa04050a.toInt()))
        }
    }
    private val closeControls=Runnable{liveControls.visibility=View.GONE}
    private fun lineKey(item:Entry,owner:String)="line."+digest(owner+"\n"+item.group+"\n"+item.title)
    private fun lineIndex(item:Entry,owner:String):Int {
        if(!item.live || item.versions.isEmpty())return 0
        val saved=prefs.getString(lineKey(item,owner),null)?:return 0
        return item.versions.indexOfFirst{digest(it.url)==saved}.coerceAtLeast(0)
    }
    private fun chooseLine(item:Entry,src:Source){
        val selected=lineIndex(item,src.key)
        val labels=item.versions.indices.map{"线路 "+(it+1)}.toTypedArray()
        AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(item.title+"  ·  选择直播线路")
            .setSingleChoiceItems(labels,selected){dialog,i->
                dialog.dismiss()
                if(current!==item || playingSource!==src)return@setSingleChoiceItems
                val route=item.versions[i]
                if(!src.http && route.url.startsWith("http:",true)){
                    notifyUser("此线路需要在片源中允许 HTTP");return@setSingleChoiceItems
                }
                prefs.edit().putString(lineKey(item,src.key),digest(route.url)).apply()
                if(i!=selected || engine?.playerError!=null || recovery?.exhausted==true){
                    startPlayer(item,playingRow,src,!full,src.key)
                    notifyUser("已切换至线路 "+(i+1))
                }
            }.setNegativeButton("取消",null).show()
    }

    private fun revealLive(){
        val e=current?:return
        val s=playingSource?.takeUnless{e.url.startsWith("asset:")}
        channelBanner.visibility=View.GONE
        val controls=liveControls
        controls.removeAllViews()
        controls.visibility=View.VISIBLE
        val headline=root.copyLine(e.title,54,true)
        val subline=root.copyLine((s?.label?:"本地播放")+"    ·    ↑ 频道列表     ↓ 节目指南",24)
        controls.put(headline,-1,86)
        controls.put(subline,-1,55)
        controls.put(View(this).apply{background=glass(0x99ffffff.toInt(),4)},-1,5,0,12)
        if(s!=null)guide.nowAndNext(s,e){info->
            if(current===e && info.isNotBlank()){
                headline.text=info.substringBefore("    ·    ")
                subline.text=e.title+"    ·    "+info.substringAfter("    ·    ",e.group.replace(GroupPath.SEP,'›'))
            }
        }
        val row=LinearLayout(this).apply{clipChildren=false}
        val fav=currentOwner.isNotBlank() && vault.saved(currentOwner,true).any{it.url==e.url}
        fun addButton(label:String,action:()->Unit){
            val b=root.pill(label){closeControls.run();action()}
            b.setPadding(root.px(16),0,root.px(16),0)
            row.put(b,-2,61,if(row.childCount==0)0 else 12)
        }
        addButton("频道列表"){openGrouped(false)}
        if(e.versions.size>1 && s!=null)addButton("线路 "+(lineIndex(e,s.key)+1)+"/"+e.versions.size){chooseLine(e,s)}
        addButton("节目指南"){openGrouped(true)}
        addButton("节目源"){RegionalGuide.links(this)}
        addButton(if(fav)"已收藏" else "收藏"){
            if(currentOwner.isNotEmpty())notifyUser(if(vault.toggle(currentOwner,e))"已收藏" else "已移出收藏")
        }
        addButton("音量"){
            val p=engine?:return@addButton
            AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert).setTitle("播放音量")
                .setSingleChoiceItems((0..10).map{(it*10).toString()+"%"}.toTypedArray(),(p.volume*10).toInt()){d,i->
                    d.dismiss();if(engine===p){p.volume=i/10f;prefs.edit().putInt("vodVolume",i*10).apply()}
                }.show()
        }
        addButton("小窗播放"){expand(false)}
        addButton("停止播放"){stop();open(page)}
        addButton("字幕"){pickTrack(true)}
        addButton("清晰度"){pickTrack(false)}
        addButton("解码 "+decodeChoices[decodeMode]){chooseVideoDecoder()}
        addButton("片源"){openLiveMenu(KeyEvent.KEYCODE_DPAD_RIGHT)}
        controls.put(root.strip(row).apply{setPadding(0,0,0,0)},-1,80,0,22)

        row.getChildAt(0).requestFocusFromTouch()
        root.removeCallbacks(closeControls);root.postDelayed(closeControls,5200)
    }


    private fun tuneGuide(src:Source,items:List<Entry>,target:Entry){
        val row=if(!prefs.getBoolean("classicLive",false) || target.group.isBlank())items.indexOf(target)
            else items.asSequence().filter{it.group==target.group}.indexOf(target)
        if(row<0)return
        play(target,row,src,true,stayInGuide=true){allowed->
            activate(allowed)
            if(full)expand(false)
            browsing=allowed
            open(1,restore=PlaybackMenu(1,items,target.group,row,null))
            if(!wideLive){
                list.requestFocusFromTouch()
                list.setSelectionFromTop(row,list.height/3)
                showGuide(row)
                val bound=list.adapter
                list.post{if(!full && page==1 && list.adapter===bound && list.hasFocus() && current?.url==target.url){
                    list.setSelectionFromTop(row,list.height/3);showGuide(row)
                }}
            }
        }
    }
    private fun browseGuide(){
        val src=active?:return
        val start=guideItems.getOrNull(list.selectedItemPosition)
            ?:parentList.firstOrNull{it.url==current?.url}?:guideItems.firstOrNull()?:return
        val items=parentList
        liveBrowser.show(src,items,start,group,true,groupDelimiter(src),emptySet(),emptyList()){
            tuneGuide(src,items,it)
        }
    }

    private fun openGrouped(epg:Boolean){
        val playing=current ?: return
        val src=playingSource?.takeIf{playing.url.startsWith("asset:").not()}
        if(src!=null && dates.expired(src)){sourceMenu();return}
        channelBanner.visibility=View.GONE
        fun present(items:List<Entry>){
            if(!full||current!==playing||isDestroyed)return
            if(items.isEmpty()){notifyUser("暂无可用频道");return}
            if(epg && src==null){notifyUser("本地测试片没有节目单");return}
            val fav=src?.let{vault.saved(it.key,true).map{v->v.url}.toSet()}.orEmpty()
            val recent=src?.let{vault.saved(it.key,false)}.orEmpty()
            liveBrowser.show(src,items,playing,playing.group,epg,src?.let{groupDelimiter(it)}.orEmpty(),fav,recent){ target->
                if(liveBrowser.inGuide && src!=null){tuneGuide(src,items,target);return@show}
                val index=if(!prefs.getBoolean("classicLive",false) || target.group.isBlank())items.indexOf(target) else items.asSequence().filter{it.group==target.group}.indexOf(target)
                if(src==null)play(target,index,null)
                else play(target,index,src){allowed->
                    activate(allowed);page=1;sourceTitle.text=allowed.label
                    installTree(allowed,items,target.group,position=index)
                }
            }
        }
        if(src==null)present(liveRows.map{it.value})
        else if(page==1 && parentList.isNotEmpty() && src.key==active?.key)present(parentList)
        else loadLive(src,false,{full&&current===playing}){data,_->present(data?:liveRows.map{it.value})}
    }

    private fun openLiveMenu(key: Int) {
        channelBanner.visibility=View.GONE
        browsing = active
        if (dates.expired(active)) { sourceMenu(); return }
        browsingGroup = group.orEmpty()
        catalogItems = if (page == 1) parentList else emptyList()
        when (key) {
            KeyEvent.KEYCODE_DPAD_RIGHT -> sourceMenu()
            KeyEvent.KEYCODE_DPAD_LEFT -> showGroups()
            else -> channelMenu(liveRows.map { it.value }, if (page == 1) active else null)
        }
    }

    private fun showGroups() {
        val src = browsing
        if (src == null) sourceMenu()
        else if (catalogItems.isEmpty()) browse(src) else groupMenu()
    }

    private fun entries(position: Int = -1) {
        val items = if (group.isNullOrEmpty()) parentList else parentList.filter { it.group == group }
        val node = sidePanel?.tree?.leaf(group)
        title.text = node?.name ?: group?.ifEmpty { menus[page] } ?: menus[page]
        if (node != null) sourceTitle.text = active?.label.orEmpty() + "   /   " + node.path
        val key = active?.key
        val suffix = digest(group.orEmpty())
        val saved = if (page == 1 && position < 0) prefs.getInt(key+".row."+suffix, -1) else -1
        val restore = saved in items.indices && prefs.getString(key+".last."+suffix,null) == digest(items[saved].url)
        val at = if (restore) saved else position.coerceAtLeast(0)
        display(items, at)
        if (page == 1) {
            guideItems = items
            guide.resetTime()
            showGuide(at)
            hint.text = ""
        }
    }

    private fun display(items: List<Entry>, position: Int = 0) {
        hint.text = if (items.firstOrNull()?.url?.startsWith("asset:") == true)
            "本地演示 · 每台使用同一测试片" else "确定播放 · 长按收藏或取消"
        val owner=active?.key.orEmpty()
        val secondary:((Int)->String?)?=if(page in 4..5) { index ->
            val item=items[index]
            val ms=vault.position(owner,item)
            val time=if(page==5 && item.watchedAt>0) {
                val stamp=java.time.Instant.ofEpochMilli(item.watchedAt).atZone(java.time.ZoneId.systemDefault())
                val day=when(stamp.toLocalDate()) {
                    java.time.LocalDate.now() -> "今天"
                    java.time.LocalDate.now().minusDays(1) -> "昨天"
                    else -> stamp.toLocalDate().toString()
                }
                day+" "+stamp.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))+"   ·   "
            } else ""
            time+if(item.live) "直播   ·   "+active?.label.orEmpty() else if(vault.completed(owner,item)) "已看完" else if(ms>0) "续播至 "+ms/60000+" 分钟" else item.meta.ifBlank { "点播" }
        } else null
        rows(items.map { it.title },position,subtitle=secondary,stations=items) { i ->
            val item = items[i]
            play(item, i, previewOnly = page == 1 && item.live && !full)
        }
        liveRows = items.withIndex().filter { it.value.live }
        if (items.firstOrNull()?.url?.startsWith("asset:") == true) return
        list.setOnItemLongClickListener { _, _, i, _ ->
            val item = items[i]
            if (item.url.isNotEmpty()) {
                val added = vault.toggle(active?.key.orEmpty(), item)
                notifyUser(if (added) "已收藏" else "已取消收藏")
                if (page == 4) savedList(true)
            } else notifyUser("请进入剧集后收藏单集")
            true
        }
    }

    private val stationArt=PosterLoader()
    private val savedArt by lazy { PosterLoader() }
    private lateinit var artwork:ImageView
    private var savedItems=emptyList<Entry>()
    private fun savedList(favorites: Boolean) {
        val items = vault.saved(active?.key.orEmpty(), favorites)
        savedItems=items
        if (items.isNotEmpty()) display(items)
        else rows(listOf(if (favorites) "暂无收藏  ·  去浏览" else "暂无历史  ·  去浏览")) { open(0) }
    }

    private var managedSources=emptyList<Source>()
    private var sourceDialog:AlertDialog?=null
    private fun sourceSummary(index:Int) {
        val footer=preview.getChildAt(3) as TextView
        val src=managedSources.getOrNull(index-3)
        if(src==null) {
            footer.background=null
            footer.setPadding(0,0,0,0)
            footer.text=when(index) {
                1 -> "批量添加 Xtream\n每行输入一个订阅地址，自动识别账号和密码。"
                2 -> "添加 M3U 片源\n粘贴完整链接，或分步输入 URL、用户名和密码。"
                else -> "局域网片源管理\n"+lanAddress()+"\n选择第一项查看密码，支持手机和电脑。"
            }
            hint.text="选择账号可切换、刷新或移除"
            return
        }
        val summary=android.text.SpannableStringBuilder()
        fun line(value:String,color:Int) {
            val start=summary.length
            summary.append(value)
            summary.setSpan(android.text.style.ForegroundColorSpan(color),start,summary.length,33)
        }
        line(if(src.xtream) "Xtream" else "M3U",mint)
        line("    "+(expiryLine(src) ?: src.label),muted)
        for((key,value) in src.detailFields(false)) {
            line("\n$key   ",muted)
            line(value,TvStyle.primary)
        }
        footer.background=box(0xb0193045.toInt(),14)
        footer.setPadding(dp(16),dp(10),dp(16),dp(10))
        footer.text=summary
        hint.text=if(src.xtream) "确定管理   ·   长按确定查看密码" else "确定管理   ·   长按确定查看完整地址"
    }
    private fun showSourceDetails(src:Source) {
        if(src !in sources || page!=6 || full) return
        sourceDialog?.dismiss()
        val content=text("",17,TvStyle.primary).apply {
            setPadding(dp(24),dp(14),dp(24),dp(14))
            setLineSpacing(dp(4).toFloat(),1f)
            isSaveEnabled=false
        }
        fun render(show:Boolean){
            content.text=src.detailFields(show).joinToString("\n\n"){ (key,value) -> "$key\n$value" }
        }
        render(false)
        val revealLabel=if(src.xtream) "显示密码" else "显示完整地址"
        val dialog=AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert)
            .setTitle(if(src.xtream) "Xtream 片源明细" else "M3U 片源明细")
            .setView(ScrollView(this).apply {addView(content)})
            .setNegativeButton("关闭",null).setPositiveButton(revealLabel,null).create()
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        sourceDialog=dialog
        dialog.show()
        val button=dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        var revealed=false
        val hide=Runnable { revealed=false; render(false);button.text=revealLabel }
        button.setOnClickListener {
            content.removeCallbacks(hide)
            if(revealed) hide.run() else {
                revealed=true
                render(true)
                button.text=if(src.xtream) "隐藏密码" else "隐藏地址"
                content.postDelayed(hide,20000)
            }
        }
        dialog.setOnDismissListener {
            content.removeCallbacks(hide)
            content.text=""
            if(sourceDialog===dialog) sourceDialog=null
        }
        button.requestFocus()
    }
    private fun manage() {
        updateWebPanel()
        val ordered=sources.sortedBy { dates.priority(it) }
        managedSources=ordered
        rows(listOf("局域网管理  ·  地址与密码","＋  批量添加 Xtream", "＋  添加 M3U 片源") +
            ordered.map { (if (it.key == active?.key) "✓  " else "") + it.label }, subtitle = { ordered.getOrNull(it-3)?.let { src -> (if(src.xtream) "Xtream" else "M3U") + when(dates.priority(src)) { 2 -> "   ●  已过期"; 1 -> "   ◆  即将到期"; else -> "" } + (expiryLine(src)?.let { line -> "    "+line } ?: "") } }) { i ->
            if (locked) return@rows
            if(i==0) webImport()
            else if(i==1)importDialog(false)
            else if(i==2)AlertDialog.Builder(this,android.R.style.Theme_Material_Dialog_Alert).setTitle("添加 M3U")
                .setItems(arrayOf("完整 M3U 地址 · 支持批量","分步添加 · URL、用户名、密码、EPG")){_,choice->
                    if(choice==0)importDialog(true)
                    else M3uSetup(this){source->
                        when{
                            locked->false
                            sources.any{it.key==source.key}->{notifyUser("片源已存在");false}
                            save(sources+source)->{selectAvailable();open(6);notifyUser("已添加 M3U 片源");true}
                            else->false
                        }
                    }.show()
                }.show()
            else {
                val src = ordered[i-3]
                val actions = mutableListOf(if (dates.expired(src)) "已过期 · 刷新到期日期" else "切换至此片源", "移除片源", "分组层级设置")
                val wasExpired = dates.expired(src)
                if (src.xtream && !wasExpired) actions.add("刷新到期日期")
                val detailsIndex=actions.size
                actions.add("查看片源明细")
                val linksIndex=actions.size
                actions.add("官方节目表与内置 EPG 链接")
                if(!src.xtream)actions.add("自定义 EPG / 节目单")
                val hideIndex=actions.size
                actions.add("隐藏直播分组  ·  "+prefs.getStringSet(src.key+".hiddenLive",null).orEmpty().size)
                actions.add("取消")
                AlertDialog.Builder(this).setTitle(src.label + (expiryLine(src)?.let { "\n" + it } ?: ""))
                    .setItems(actions.toTypedArray()) { _, choice ->
                        if(choice==hideIndex){hiddenGroups(src);return@setItems}
                        if(choice==linksIndex){RegionalGuide.links(this);return@setItems}
                        if(!src.xtream && choice==linksIndex+1){editGuide(src);return@setItems}
                        if(choice==detailsIndex){showSourceDetails(src);return@setItems}
                        if ((choice == 3 && src.xtream && !wasExpired) || (choice == 0 && (wasExpired || dates.expired(src)))) {
                            dates.refresh(src)
                            notifyUser("正在刷新到期日期")
                            return@setItems
                        }
                        if (choice == 2) chooseDelimiter(src)
                        else if (choice == 0) {
                            activate(src)
                            open(1)
                        } else if (choice == 1) {
                            AlertDialog.Builder(this).setTitle("确定移除这个片源和观看记录？")
                                .setNegativeButton("取消", null)
                                .setPositiveButton("移除") { _, _ ->
                                    val next = sources.filterNot { it.key==src.key }
                                    if (save(next)) {
                                        if (currentOwner == src.key) stop()
                                        vault.forget(src.key)
                                        dates.remove(src.key)
                                        expansions.remove(src.key)
                                        prefs.edit().remove(src.key+".hiddenLive").remove(src.key+".delimiter").apply()
                                        catalogIo.execute { runCatching { catalogs.remove(src.key) } }
                                        if (active == src) activate(available().firstOrNull())
                                        open(6)
                                    }
                                }.show()
                        }
                    }.show()
            }
        }
        list.setOnItemLongClickListener { _,_,i,_ ->
            val src=ordered.getOrNull(i-3) ?: return@setOnItemLongClickListener false
            showSourceDetails(src)
            true
        }
    }

    private fun editGuide(src:Source){
        val field=EditText(this).apply{
            setLines(3);isSaveEnabled=false
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            hint="XMLTV / XMLTV.GZ，每行一个地址"
            setText(RegionalGuide.lines(src.guideUrls))
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
        val dialog=AlertDialog.Builder(this).setTitle("自定义 EPG / 节目单")
            .setMessage("优先使用自定义节目单，缺失时自动匹配大陆、香港、台湾节目。清空后保存可恢复默认。")
            .setView(field).setPositiveButton("保存",null).setNegativeButton("取消",null).create()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnShowListener{
            dialog.getButton(-1).setOnClickListener{
                val urls=runCatching{RegionalGuide.custom(field.text.toString(),src.http)}.getOrElse{field.error="最多 8 条有效链接，请检查协议和 HTTP 授权";return@setOnClickListener}
                val replacement=Source.fromConfig(src.config().put("guides",urls))
                if(src in sources && save(sources.map{if(it===src)replacement else it})){
                    if(active?.key==src.key)activate(replacement)
                    if(playingSource?.key==src.key)playingSource=replacement
                    dialog.dismiss();open(6);notifyUser("节目单已保存")
                }
            }
        }
        dialog.show()
    }

    private fun activate(src: Source?) {
        active = src
        prefs.edit().putString("active", src?.key).apply()
    }

    private var webWriting=false
    private fun save(next: List<Source>): Boolean {
        if(webWriting) { notifyUser("正在保存网页片源，请稍后重试"); return false }
        if (runCatching { vault.save(next) }.isFailure) {
            notifyUser("保存失败，请检查电视存储空间")
            return false
        }
        sources = next
        return true
    }

    private val manager=WebImport(::manageFromPC)
    private var lan:LanManager?=null
    @Volatile private var lanCode=""
    private fun resetCode() {
        val random=java.security.SecureRandom()
        lanCode=(1..10).joinToString("") { random.nextInt(10).toString() }
        prefs.edit().putString("lanCode",lanCode).apply()
    }
    private fun startLan() {
        lanCode=prefs.getString("lanCode","").orEmpty()
        if(lanCode.isBlank()) resetCode()
        lan=runCatching {
            LanManager(assets.open("manager.html").bufferedReader().use { it.readText() },{lanCode},manager::request)
        }.getOrNull()
    }
    private fun lanAddress()=when {
        lan!=null -> LanManager.address()
        prefs.getBoolean("lanEnabled",true) -> "端口 18080 不可用，请点击重试"
        else -> "网页管理已关闭"
    }
    private fun webImport() {
        val dialog=AlertDialog.Builder(this).setTitle("局域网片源管理")
            .setMessage(if(lan==null) lanAddress() else lanAddress()+"\n管理密码    "+lanCode+"\n\n手机或电脑连接同一家庭网络。HTTP 明文传输，仅限可信网络。")
            .setNegativeButton("返回",null)
            .setPositiveButton(if(lan==null) "开启 / 重试" else "关闭服务") { _,_ ->
                val enable=lan==null
                prefs.edit().putBoolean("lanEnabled",enable).apply()
                if(enable) startLan() else { lan?.close(); lan=null }
                if(page==6) updateWebPanel()
                if(enable) webImport()
            }
        if(lan!=null) dialog.setNeutralButton("重置密码") { _,_ -> resetCode(); webImport() }
        dialog.show()
    }
    private fun updateWebPanel() {
        val footer=preview.getChildAt(3) as TextView
        footer.background=null
        footer.setPadding(0,0,0,0)
        footer.text=""
        footer.layoutParams=LinearLayout.LayoutParams(-1,dp(when {page==6 -> 174;page>=4 ->124;else ->0}))
        footer.tvType(15)
        footer.setTextColor(muted)
        footer.setLineSpacing(0f,if(page==6) 1.35f else 1f)
        if(page==6) sourceSummary(list.selectedItemPosition)
    }
    private fun <T> onScreen(action:()->T):T {
        val task=java.util.concurrent.FutureTask<T> { action() }
        root.post(task)
        return task.get()
    }
    private fun manageFromPC(data:JSONObject,incoming:List<Source>):JSONObject {
        val result=JSONObject()
        val action=data.getString("action")
        var removed:Source?=null
        val next=onScreen {
            check(!locked && !webWriting && !isDestroyed && !isFinishing)
            val seen=sources.mapTo(mutableSetOf()){it.key}
            val fresh=incoming.filter { seen.add(it.key) }
            result.put("added",fresh.size).put("duplicates",incoming.size-fresh.size)
            val id=data.optString("id")
            val target=sources.firstOrNull { it.key==id }
            val updated=when(action) {
                "add" -> sources+fresh
                "rename" -> {
                    require(target!=null)
                    val name=data.getString("name").trim()
                    require(name.length in 1..80 && name.none { it.isISOControl() })
                    sources.map { if(it.key==id) Source.fromConfig(it.config().put("alias",name)) else it }
                }
                "remove" -> {
                    require(target!=null && data.optBoolean("confirm"))
                    if(id==currentOwner || id==active?.key || id==vodSource?.key || id==browsing?.key) {
                        result.put("error","此片源正在使用，请先在电视切换片源")
                        sources
                    } else { removed=target; sources-target }
                }
                else -> sources
            }
            if(updated!=sources) { webWriting=true; updated } else null
        }
        if(next!=null) {
            val saved=runCatching { vault.save(next) }.isSuccess
            onScreen {
                webWriting=false
                if(!saved) result.put("error","电视保存失败")
                else {
                    sources=next
                    active=next.firstOrNull { it.key==active?.key }
                    removed?.let { dates.remove(it.key) }
                    if(active==null) selectAvailable()
                    if(page==6 && !full && !isDestroyed) {
                        val pos=list.selectedItemPosition
                        manage()
                        if(pos>=0) list.setSelection(pos.coerceAtMost(list.count-1))
                    }
                }
            }
        }
        return onScreen {
            val rows=org.json.JSONArray()
            for(src in sources) rows.put(JSONObject().put("id",src.key).put("name",src.label)
                .put("type",if(src.xtream) "Xtream" else "M3U").put("active",src.key==active?.key)
                .put("playing",src.key==currentOwner).put("expiry",dates.cachedLine(src)))
            result.put("sources",rows)
        }
    }

    private fun importDialog(m3u: Boolean) {
        val form = stack().apply { setPadding(dp(22), 0, dp(22), 0) }
        val input = EditText(this).apply {
            hint = if (m3u) "输入 M3U 地址，每行一条" else "粘贴 get.php 或 player_api.php 链接，每行一条"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setLines(3)
            tvType(15)
            isSaveEnabled = false
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or
                android.view.inputmethod.EditorInfo.IME_FLAG_FORCE_ASCII or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
        val allow = CheckBox(this).apply { text = "允许此片源使用 HTTP（账号和内容明文传输）" }
        form.addView(input)
        val epg=EditText(this).apply{hint="EPG / XMLTV 地址（可选，应用于本批片源）";isSaveEnabled=false;setSingleLine()}
        if(m3u)form.addView(epg)
        form.addView(allow)
        val dialog = AlertDialog.Builder(this).setTitle(if (m3u) "添加 M3U" else "批量添加 Xtream")
            .setView(form).setNegativeButton("取消", null).setPositiveButton("导入", null).create()
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val guides=runCatching{RegionalGuide.custom(epg.text.toString(),allow.isChecked)}.getOrElse{epg.error="请检查 EPG 地址和 HTTP 授权";return@setOnClickListener}
                val known = sources.mapTo(mutableSetOf()) { it.key }
                val items = mutableListOf<Source>()
                var invalid = 0
                var dup = 0
                input.text.toString().replace("：／／","://").lineSequence().map { it.trim() }.filter { it.isNotBlank() }.forEach {
                    val src = runCatching { Source.parse(it, allow.isChecked, m3u) }.getOrNull()
                    if (src == null) invalid++ else if (!known.add(src.key)) dup++ else items.add(if(m3u)Source.fromConfig(src.config().put("guides",guides)) else src)
                }
                val summary = "新增 ${items.size}  ·  重复 $dup  ·  无效 $invalid"
                if (items.isEmpty()) {
                    input.error = summary + "，请检查地址及 HTTP 授权"
                } else if (save(sources + items)) {
                    if (active == null) selectAvailable()
                    dialog.dismiss()
                    open(6)
                    hint.text = summary
                }
            }
        }
        dialog.show()
    }

    private fun play(item: Entry, row: Int = -1, src: Source? = active, previewOnly: Boolean = false, stayInGuide:Boolean=false, commit: ((Source) -> Unit)? = null) {
        if (!item.url.startsWith("asset:") && dates.expired(src)) {
            reconcileDates()
            if (full) sourceMenu()
            return
        }
        if (src != null && !src.xtream && !src.http && item.url.startsWith("http:", true)) {
            AlertDialog.Builder(this)
                .setTitle("允许此片源播放 HTTP 频道？")
                .setMessage("这些频道使用未加密连接，播放地址和内容可能被网络中的其他人读取或修改。仅在信任此片源和网络时允许。")
                .setNegativeButton("取消", null)
                .setPositiveButton("允许并记住") { _, _ ->
                    val updated = Source.fromConfig(src.config().put("http", true))
                    if (sources.any { it.key == src.key } && save(sources.map { if (it.key == src.key) updated else it })) {
                        if (commit == null) activate(updated)
                        play(item, row, updated, previewOnly, stayInGuide, commit)
                    }
                }.show()
            return
        }
        if (src != null) commit?.invoke(src)
        if (item.live && page == 1 && src != null) {
            prefs.edit().putString(src.key+".group", group.orEmpty())
                .putString(src.key+".last."+digest(group.orEmpty()), digest(item.url))
                .putInt(src.key+".row."+digest(group.orEmpty()), row).apply()
        }
        playingRow = row
        if (full && row >= 0) list.setSelection(row)
        val owner = if (item.url.startsWith("asset:")) "" else src?.key.orEmpty()
        if (current?.url == item.url && owner == currentOwner && engine?.playerError == null && engine?.playbackState != Player.STATE_ENDED && recovery?.exhausted!=true) {
            rememberMenu(row)
            if(!stayInGuide)expand(true)
            return
        }
        startPlayer(item,row,src,previewOnly,owner)
    }

    private fun startPlayer(item:Entry,row:Int,src:Source?,previewOnly:Boolean,owner:String,resumeState:ResumeState?=null) {
        val streamUrl=if(item.live && item.versions.isNotEmpty())item.versions[lineIndex(item,owner)].url else item.url
        val previousMenu=origin
        stop(keepFull = full && (item.live || resumeState!=null))
        playingSource=src
        val token = ++session
        current = item
        currentOwner = owner
        if(item.live && page==1 && !full && !wideLive)sidePanel?.show(group)
        if(resumeState==null) rememberMenu(row) else origin=previousMenu
        screen.isFocusable=!full
        val mode = prefs.getInt("buffer", 1)
        val times = arrayOf(intArrayOf(4000,12000,1000,2000,24), intArrayOf(10000,25000,2000,4000,48),
            intArrayOf(20000,50000,2500,5000,80))[mode]
        val load = DefaultLoadControl.Builder().setBufferDurationsMs(times[0],times[1],times[2],times[3])
            .setTargetBufferBytes(times[4] * 1024 * 1024).build()
        val agents=if(item.live && src?.xtream==true) LiveAgents(prefs,owner) else null
        val network=androidx.media3.datasource.DataSource.Factory {
            DefaultHttpDataSource.Factory().setUserAgent(agents?.value ?: "FlowTV/0.2").createDataSource()
        }
        var retriedEmptyQuery = false
        val allowHttp = src?.http == true
        val upstream = androidx.media3.datasource.ResolvingDataSource.Factory(network) { spec ->
            if (spec.uri.scheme != "https" && !(allowHttp && spec.uri.scheme == "http"))
                throw java.io.IOException("Unsupported media protocol")
            spec
        }
        val factory = DefaultMediaSourceFactory(
            if (owner.isEmpty()) DefaultDataSource.Factory(this) else upstream
        )
        val extensions = when (audioMode) {
            1 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
            2 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
            else -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
        }
        val renderers = DefaultRenderersFactory(this).setExtensionRendererMode(extensions)
        if (!item.live) {
            val modeAtStart=decodeMode
            renderers.setEnableDecoderFallback(true)
            renderers.setMediaCodecSelector { mime,secure,tunnel ->
                val codecs=androidx.media3.exoplayer.mediacodec.MediaCodecSelector.DEFAULT
                    .getDecoderInfos(mime,secure,tunnel)
                if (mime.startsWith("video/")) codecs.forEach { codec ->
                    codecTypes[codec.name]=when {
                        codec.hardwareAccelerated -> "硬解"
                        codec.softwareOnly -> "软解"
                        else -> codec.name
                    }
                }
                if (modeAtStart==0 || !mime.startsWith("video/")) codecs else codecs.sortedByDescending {
                    if(modeAtStart==1) it.hardwareAccelerated else it.softwareOnly
                }
            }
        }
        val player = ExoPlayer.Builder(this, renderers).setLoadControl(load).setMediaSourceFactory(factory).build()
        audioDecoder = ""
        videoDecoder = ""
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (session != token) return
                audioDecoder = decoderName
                android.util.Log.i("FlowAudio", "decoder=$decoderName format=${player.audioFormat?.sampleMimeType}")
            }
            override fun onVideoDecoderInitialized(eventTime: AnalyticsListener.EventTime, decoderName: String, initializedTimestampMs: Long, initializationDurationMs: Long) {
                if (session == token) videoDecoder = decoderName
            }
            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                if (session == token) android.util.Log.i("FlowAudio", "Audio output advancing")
            }
        })
        engine = player
        val live=if(item.live) LiveRecovery(player,{session==token && engine===player}){notice->
            reconnectHint.text=notice.orEmpty()
            reconnectHint.visibility=if(notice==null)View.GONE else View.VISIBLE
            caption.text=(notice?:"▶")+"  ·  "+item.title
        } else null
        recovery=live
        screen.visibility=View.VISIBLE
        screen.getChildAt(0).visibility=View.GONE
        video.player = player
        video.visibility = View.VISIBLE
        caption.text = "正在连接  ·  " + item.title
        val playGroup = if (page == 1) group.orEmpty() else item.group
        player.addListener(object : Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                if (session == token && page == 1 && !full && videoSize.width > 0) preview.requestLayout()
            }
            override fun onRenderedFirstFrame() {
                if (session != token) return
                agents?.success()
                if (firstFrame) return
                firstFrame = true
                screen.getChildAt(0).visibility=View.GONE
                if(!full && (wideLive || page in 2..3))chrome()
                if(!sampledPlayback && item.live && src?.xtream==true &&
                    applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    root.postDelayed({
                        if(!sampledPlayback && session==token && player.isPlaying && !isDestroyed){
                            sampledPlayback=true
                            dates.refresh(src) { android.util.Log.i("FlowLive","Playback check: "+it) }
                        }
                    },4500)
                }
                caption.text = "▶  " + item.title
                if(full && item.live && src!=null && owner.isNotBlank() && drawer.visibility!=View.VISIBLE) {
                    channelBanner.text=item.title
                    channelBanner.visibility=View.VISIBLE
                    root.removeCallbacks(hideChannel)
                    root.postDelayed(hideChannel,3500)
                    guide.nowAndNext(src,item){ if(token==session && full && channelBanner.isShown) channelBanner.text=item.title+"\n"+it }
                }
                if (owner.isNotEmpty()) {
                    vault.record(owner, item)
                    if (item.live) {
                        vault.rememberLive(owner,item)
                        prefs.edit().putString("lastLiveSource",owner)
                            .putString("lastLiveGroup",playGroup).apply()
                    }
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (session != token) return
                val response=generateSequence<Throwable>(error){it.cause}.filterIsInstance<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>().firstOrNull()
                val status=response?.responseCode
                if(live?.error(error,status)==true)return
                if(status==401 && src!=null) {
                    val reason=src.playbackError(response)
                    android.util.Log.i("FlowLive","HTTP 401 · "+agents?.name)
                    if(agents!=null && agents.advance()) {
                        caption.text="401 · $reason · 重试 "+agents.name
                        player.setMediaItem(MediaItem.fromUri(streamUrl))
                        player.prepare()
                        player.play()
                        return
                    }
                    if(full) expand(false) else if(wideLive)chrome()

                    val hint=if(agents==null) "" else if(LiveAgents.mode(prefs)<0) "已尝试 4 种标识" else "当前标识 "+agents.name
                    caption.text="HTTP 401 · 服务端：$reason  $hint"
                    notifyUser(caption.text.toString())
                    if(src.xtream) dates.refresh(src) { report ->
                        android.util.Log.i("FlowLive","401 check: "+report)
                        if(session==token && player.playerError!=null) {
                            caption.text="401 · $reason · $report"
                            notifyUser(caption.text.toString())
                        }
                    }
                    return
                }
                // Some live gateways require a query delimiter even for an empty query.
                // Retry only the original playlist, never modify signed queries or segments.
                if (!retriedEmptyQuery && !firstFrame && status == 400 && item.live &&
                    src?.xtream == false && streamUrl.substringAfter('?', "-").isEmpty() &&
                    (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.dataSpec?.uri.toString() == streamUrl) {
                    retriedEmptyQuery = true
                    player.setMediaItem(MediaItem.fromUri(streamUrl + "_flowtv=1"))
                    player.prepare()
                    player.play()
                    return
                }
                if (full) expand(false)
                caption.text = "播放失败  ·  " + (status?.let { "HTTP $it" } ?: error.errorCodeName)
            }
            override fun onPlayWhenReadyChanged(playWhenReady:Boolean,reason:Int){
                if(session!=token || live==null)return
                if(playWhenReady)live.state(player.playbackState)
                else {live.cancel();reconnectHint.visibility=View.GONE}
            }
            override fun onIsPlayingChanged(isPlaying:Boolean){
                live?.playing(isPlaying)
            }
            override fun onPlaybackStateChanged(state: Int) {
                if(session!=token)return
                if(live!=null){live.state(state);return}
                if (state == Player.STATE_ENDED) {
                    savePosition()
                    expand(false)
                    caption.text = "已播完  ·  " + item.title
                }
            }
        })
        val resume = resumeState?.position ?: if (item.live || owner.isEmpty()) 0L else vault.position(owner, item)
        player.volume=prefs.getInt("vodVolume",100).coerceIn(0,100)/100f
        if (resumeState!=null) player.setPlaybackSpeed(resumeState.speed)
        player.setMediaItem(MediaItem.fromUri(streamUrl), resume)
        if (owner.isEmpty() && !item.live) player.repeatMode = Player.REPEAT_MODE_ONE
        player.prepare()
        player.playWhenReady=resumeState?.playing ?: true
        if (!previewOnly) {
            if (full && !item.live) transport.bind(player,item.title) else expand(true)
        }
    }

    private val channelBanner by lazy {
        text("",16).apply {
            visibility=View.GONE
            maxLines=2
            ellipsize=TextUtils.TruncateAt.END
            background=box(0xe6091727.toInt())
            setPadding(dp(16),dp(10),dp(16),dp(10))
            screen.addView(this,FrameLayout.LayoutParams(-2,-2,Gravity.START or Gravity.BOTTOM).apply {setMargins(dp(24),0,dp(24),dp(24))})
        }
    }
    private val hideChannel=Runnable { channelBanner.visibility=View.GONE }
    private fun savePosition() {
        val item = current ?: return
        val player = engine ?: return
        if (firstFrame && !item.live && currentOwner.isNotEmpty()) {
            val end = player.playbackState == Player.STATE_ENDED ||
                (player.duration > 0 && player.currentPosition >= player.duration - 3000)
            vault.savePosition(currentOwner, item, if (end) 0L else player.currentPosition,end)
        }
    }

    private data class PlaybackMenu(val page:Int,val items:List<Entry>,val group:String?,
                                    val row:Int,val location:VodShelf.Location?)
    private var origin:PlaybackMenu?=null
    private var restored=false
    private var previewFromResults=false
    private fun rememberMenu(row:Int) {
        origin=when(page) {
            1 -> PlaybackMenu(page,parentList,group,row,null)
            2,3 -> PlaybackMenu(page,vodGroups,null,row,shelf.location())
            else -> PlaybackMenu(page,emptyList(),null,row,null)
        }
        restored=true
    }
    private fun canExpand():Boolean {
        val menu=origin ?: return true
        if(!restored || page!=menu.page) return false
        if(page==1) return group==menu.group && list.selectedItemPosition==menu.row
        if(page in 2..3) return shelf.location()?.let {
            it.category===menu.location?.category && it.index==menu.location.index &&
                it.version===menu.location.version && it.season==menu.location.season && it.episode==menu.location.episode
        }==true
        return true
    }
    private fun selectPreview() {
        val menu=origin
        if(menu==null || canExpand() || currentOwner.isEmpty()){ expand(true); return }
        val owner=available().firstOrNull { it.key==currentOwner }
        if(owner==null){ notifyUser("原片源不可用"); return }
        if(menu.page !in 2..3) activate(owner)
        open(menu.page,restore=menu)
        restored=true
        screen.requestFocus()
    }
    private fun utilityLayout() {
        layout.layoutDirection=if(page in 6..7 && !full) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        column.layoutDirection=View.LAYOUT_DIRECTION_LTR;preview.layoutDirection=View.LAYOUT_DIRECTION_LTR
        if(full || page !in 6..7) return
        chrome()
        column.layoutParams=LinearLayout.LayoutParams(0,-1,52f)
        preview.layoutParams=LinearLayout.LayoutParams(0,-1,45f)
        screen.layoutParams=LinearLayout.LayoutParams(root.px(336),root.px(189)).apply {gravity=Gravity.START;leftMargin=root.px(8);topMargin=root.px(340);bottomMargin=-height-topMargin}
        screen.visibility=if(engine==null || !firstFrame || engine?.playerError!=null) View.GONE else View.VISIBLE
        caption.visibility=View.GONE
        caption.gravity=Gravity.END or Gravity.CENTER_VERTICAL
        updateWebPanel()
        explain(list.selectedItemPosition.coerceAtLeast(0))
    }
    private val settingsOrder=listOf(0,9,1,10,6,11,8,3,2,4,5,7)
    private fun explain(index:Int) {
        if(full || page !in 4..7) return
        if(page in 6..7) {
            val icon=if(page==6)"▤" else if(liveRows.isNotEmpty())"▷" else list.getItemAtPosition(index)?.toString()?.substringBefore(" ").orEmpty()
            sourceTitle.layoutParams=LinearLayout.LayoutParams(root.px(141),root.px(141)).apply{topMargin=root.px(60);leftMargin=root.px(8)}
            sourceTitle.text=icon;sourceTitle.gravity=Gravity.CENTER;sourceTitle.setPadding(0,0,0,0)
            sourceTitle.setTextSize(0,root.px(58).toFloat());sourceTitle.background=root.glass(0x24ffffff,38)
            val footer=preview.getChildAt(3) as TextView
            footer.gravity=Gravity.TOP;footer.maxLines=7
            footer.layoutParams=LinearLayout.LayoutParams(-1,root.px(if(screen.isShown)276 else 415)).apply{topMargin=root.px(38);rightMargin=root.px(52);leftMargin=root.px(8)}
        }
        if(page==6){sourceSummary(index);formatInfo();return}
        if(page==7 && liveRows.isNotEmpty()){(preview.getChildAt(3) as TextView).text="本地换台测试\n选择频道，按确定测试播放。";formatInfo();return}
        val selected=savedItems.getOrNull(index)
        val owner=active
        if(selected!=null && owner!=null && selected.poster.isNotBlank()) {
            artwork.visibility=View.VISIBLE
            savedArt.bind(artwork,owner,selected.poster)
        } else artwork.visibility=View.GONE
        val footer=preview.getChildAt(3) as TextView
        footer.text=when(page) {
            4 -> (selected?.title ?: "我的收藏")+"\n确定播放，长按确定移出收藏。"
            5 -> (selected?.title ?: "最近观看")+"\n选择影片继续播放，长按确定添加收藏。"
            else -> when(settingsOrder.getOrNull(index)) {
                9 -> "视频解码\n选择自动、硬解优先或软解优先。下次播放生效。"
                10 -> "播放音量\n按确定调整播放器音量，每次调整 10%。"
                11 -> "直播布局\n横向频道或三栏预览，下次进入直播时生效。"
                8 -> "Xtream 直播标识\n自动优先使用上次成功的标识。首次按 IPTV Smarters、VLC、TiviMate、Chrome 顺序尝试。手动选择后仅使用指定标识，下次播放生效。"
                0 -> "播放缓冲\n快速换台优先启动速度，稳定模式适合网络波动。下次播放生效。"
                1 -> "音频解码  ·  确定切换，下次播放生效\n自动模式优先使用系统，不支持时使用 FFmpeg。\n${decoderInfo()}"
                6 -> "启动设置\n开启后，打开应用会全屏播放上次成功观看的直播。"
                3 -> "停止播放\n关闭当前播放窗并保存点播进度。"
                2 -> "兼容模式\n停止当前播放，进入旧版媒体库。"
                4 -> "流光 TV  0.12.0\nAndroid TV 测试版"
                else -> "维护工具\n使用本地测试片检查换台或解码，将替换当前播放。"
            }
        }
        if(page==7)formatInfo()
    }
    private fun formatInfo(){
        val footer=preview.getChildAt(3) as TextView
        val t=android.text.SpannableStringBuilder(footer.text)
        val end=t.indexOf("\n").takeIf{it>0}?:return
        t.setSpan(android.text.style.AbsoluteSizeSpan(root.px(40)),0,end,33)
        t.setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD),0,end,33)
        t.setSpan(android.text.style.ForegroundColorSpan(Color.WHITE),0,end,33)
        footer.setTextSize(0,root.px(21).toFloat());footer.setLineSpacing(root.px(12).toFloat(),1f);footer.text=t
    }
    private fun expand(value: Boolean) {
        if (full == value) return
        if (!value) { transport.release();drawer.hide();channelBanner.visibility=View.GONE }
        closeControls.run()
        full = value
        topBar.visibility=if(value) View.GONE else View.VISIBLE
        if(!value)liveBrowser.hide()
        backdrop.visibility=if(value) View.GONE else View.VISIBLE
        screen.isFocusable=!value && engine!=null
        if(value) { screen.visibility=View.VISIBLE; screen.layoutParams=LinearLayout.LayoutParams(-1,0,1f) }
        styleMenu()
        if(collectionPage){ dashboard.visibility=View.GONE; vodLayout(false) }
        if (page in 2..3 && vodGroups.isNotEmpty()) vodLayout(true)
        // Keep the same SurfaceView attached while resizing.
        if(!value && page==1 && guideItems.getOrNull(playingRow)?.url==current?.url && playingRow>=0){
            list.setSelection(playingRow)
            showGuide(playingRow)
        }else showGuide()
        chrome()
        if (value) {
            artwork.visibility=View.GONE
            side.hide()
            nav.visibility=View.VISIBLE
            column.visibility = View.GONE
            sourceTitle.visibility = View.GONE
            caption.visibility = View.GONE
            preview.getChildAt(3).visibility = View.GONE
            layout.setPadding(0,0,0,0)
            if(current?.live==false) engine?.let { transport.bind(it,current?.title.orEmpty()) }
        } else {
            nav.visibility=View.VISIBLE
            if(!wideLive)sidePanel?.show(group)
            vodFocus?.let { renderCategories(it) }
            column.visibility = if(vodTree==null) View.VISIBLE else View.GONE
            sourceTitle.visibility = View.VISIBLE
            caption.visibility = View.VISIBLE
            preview.getChildAt(3).visibility = View.VISIBLE
            layout.setPadding(dp(16),dp(12),dp(16),dp(12))
            if (page in 2..3 && vodGroups.isNotEmpty()) { vodLayout(true); shelf.enter() } else list.requestFocus()
            utilityLayout();chrome();if(wideLive)active?.let{showBand(it)}
            if(collectionPage) home() else if (dates.expired(active)) open(0)
        }
    }
    private fun stop(keepFull: Boolean = false) {
        liveBrowser.hide()
        transport.release()
        playingSource=null
        channelBanner.visibility=View.GONE
        savePosition()
        session++
        recovery?.cancel()
        recovery=null
        reconnectHint.visibility=View.GONE
        firstFrame = false
        if (!keepFull) expand(false)
        video.player = null
        engine?.release()
        engine = null
        current = null
        currentOwner = ""
        screen.isFocusable=false
        origin=null
        video.visibility = View.GONE
        screen.getChildAt(0).visibility=View.VISIBLE
        caption.text = ""
    }

    private fun back() {
        when {
            drawer.visibility == View.VISIBLE -> drawer.hide()
            !full && screen.hasFocus() -> leavePreview()
            full -> expand(false)
            guide.visibility == View.VISIBLE && guide.resetTime() -> Unit
            nav.hasFocus() && page != 0 -> open(0,true)
            band.isShown -> returnToMenu()
            vodTree!=null && !shelf.inDetail -> if(shelf.filters.hasFocus())returnToMenu() else shelf.filters.requestFocus()
            sidePanel != null && list.hasFocus() -> { sidePanel?.show(group); side.focusList() }
            sidePanel != null -> if (sidePanel?.up() != true) returnToMenu()
            vodTree!=null && side.hasFocus() -> if(!categoryUp()) returnToMenu()
            page in 2..3 && shelf.back() -> Unit
            dashboard.hasFocus() -> returnToMenu()
            list.hasFocus() -> buttons[page].requestFocus()
            page != 0 -> open(0)

            engine != null -> stop()
            else -> finish()
        }
    }
    private fun leavePreview() {
        if(previewFromResults && page in 2..3 && shelf.isShown && !shelf.inDetail){
            previewFromResults=false
            shelf.enter()
            return
        }
        when {
            collectionPage -> dashboard.enter()
            page in 2..3 && shelf.visibility==View.VISIBLE && shelf.location()!=null -> shelf.enter()
            vodTree!=null -> side.focusList()
            else -> list.requestFocus()
        }
    }
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val key = event.keyCode
        val down = event.action == KeyEvent.ACTION_DOWN
        if (down) restoreTicket++
        if(key==KeyEvent.KEYCODE_BACK && !down && consumeBack){consumeBack=false;return true}
        if(liveBrowser.isShown){
            if(key==KeyEvent.KEYCODE_BACK && down)consumeBack=true
            if(liveBrowser.key(event))return true
        }
        if(full && current?.live==true && !drawer.isShown){
            if(key in listOf(KeyEvent.KEYCODE_L,KeyEvent.KEYCODE_G)){
                if(down && event.repeatCount==0){closeControls.run();openGrouped(key==KeyEvent.KEYCODE_G)}
                return true
            }
            if(liveControls.isShown){
                if(key==KeyEvent.KEYCODE_BACK){if(down){consumeBack=true;closeControls.run()};return true}
                if(key in listOf(KeyEvent.KEYCODE_DPAD_DOWN,KeyEvent.KEYCODE_DPAD_UP)){
                    if(down){closeControls.run();openGrouped(key==KeyEvent.KEYCODE_DPAD_DOWN)}
                    return true
                }
                if(key!=KeyEvent.KEYCODE_P){
                    root.removeCallbacks(closeControls);root.postDelayed(closeControls,5200)
                    return super.dispatchKeyEvent(event)
                }
            }
        }
        if(down && key==KeyEvent.KEYCODE_P && engine!=null){if(event.repeatCount==0)expand(!full);return true}
        if(!full && page==1 && !wideLive && guide.isShown && (key==KeyEvent.KEYCODE_GUIDE || key==KeyEvent.KEYCODE_G ||
            key==KeyEvent.KEYCODE_DPAD_RIGHT && (list.hasFocus() || screen.hasFocus()))){
            if(down && event.repeatCount==0)browseGuide()
            return true
        }
        if(!full && page==1 && key==KeyEvent.KEYCODE_SEARCH){if(down && event.repeatCount==0)searchTitles(1);return true}
        if(!full && down && band.isShown && key in listOf(KeyEvent.KEYCODE_L,KeyEvent.KEYCODE_G)){band.shortcut(key==KeyEvent.KEYCODE_G);return true}
        if(!full && down && band.isShown && key==KeyEvent.KEYCODE_DPAD_UP && band.atActions()){returnToMenu();return true}
        if(!full && down && band.isShown && band.key(key))return true
        if(!full && down && shelf.isShown && vodTree!=null && !shelf.inDetail){
            if(shelf.filters.hasFocus() && key==KeyEvent.KEYCODE_DPAD_UP){returnToMenu();return true}
            if(shelf.filters.hasFocus() && key==KeyEvent.KEYCODE_DPAD_DOWN){shelf.enter();return true}
            if(shelf.hasFocus() && key==KeyEvent.KEYCODE_DPAD_UP && shelf.atTop()){shelf.filters.requestFocus();return true}
        }
        if(!full && scope.hasFocus() && key==KeyEvent.KEYCODE_DPAD_LEFT){if(down)buttons[7].requestFocus();return true}
        if(!full && nav.hasFocus() && key in listOf(KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_DOWN)){
            val i=buttons.indexOfFirst{it.hasFocus()}
            if(down && i>=0){
                if(key==KeyEvent.KEYCODE_DPAD_DOWN)enterSection(i)
                else if(i==7 && key==KeyEvent.KEYCODE_DPAD_RIGHT)scope.requestFocus() else nav.getChildAt(nav.indexOfChild(buttons[i])+if(key==KeyEvent.KEYCODE_DPAD_RIGHT)1 else -1)?.requestFocus()
            }
            return true
        }
        if(channelSearch.isShown && down){
            if(list.hasFocus() && list.selectedItemPosition==0 && key==KeyEvent.KEYCODE_DPAD_UP)return channelSearch.requestFocus()
            if((channelSearch.hasFocus() || guideButton.hasFocus()) && key==KeyEvent.KEYCODE_DPAD_DOWN)return list.requestFocus()
            if((channelSearch.hasFocus() || guideButton.hasFocus()) && key==KeyEvent.KEYCODE_DPAD_UP){returnToMenu();return true}
        }
        if(!full && key==KeyEvent.KEYCODE_DPAD_UP && !nav.hasFocus() &&
            (list.hasFocus() && list.selectedItemPosition==0 || side.hasFocus() && side.focusIndex==0 ||
             collectionPage && dashboard.hasFocus() && currentFocus?.focusSearch(View.FOCUS_UP)?.let{it in buttons}!=false)){
             if(down) returnToMenu()
             return true
        }
        if(!full && down && collectionPage && dashboard.hasFocus() && key==KeyEvent.KEYCODE_F){
            currentFocus?.performLongClick();return true
        }
        if (full && current?.live == false && transport.key(event)) return true
        if(!full && page in 2..3){
            if(key==KeyEvent.KEYCODE_DPAD_RIGHT && screen.isShown && screen.isFocusable &&
                (side.hasFocus() && vodNodes.getOrNull(side.focusIndex)===searchVod || shelf.searchRowEnd())){
                if(down && event.repeatCount==0){
                    val fromGrid=shelf.hasFocus()
                    if(screen.requestFocus()) previewFromResults=fromGrid
                }
                return true
            }
            if(shelf.confirm(event)) return true
            if(down && shelf.navigate(key)) return true
            if(key==KeyEvent.KEYCODE_SEARCH && vodTree!=null && !shelf.inDetail){
                if(down && event.repeatCount==0) searchTitles()
                return true
            }
        }
        if (!full && screen.isShown && screen.isFocusable && !(page in 2..3 && shelf.inDetail && shelf.hasFocus())) {
            if(screen.hasFocus()) {
                if(key in listOf(KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                    if(down && event.repeatCount==0) screen.performClick()
                    return true
                }
                if(key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_DOWN) {
                    if(down) leavePreview()
                    return true
                }
                if(key==KeyEvent.KEYCODE_DPAD_RIGHT && guide.visibility==View.VISIBLE) {
                    if(down) guide.forward()
                    return true
                }
            } else if(down && event.repeatCount==0 && (
                key==KeyEvent.KEYCODE_DPAD_UP && (buttons.first().hasFocus() ||
                    list.hasFocus() && list.selectedItemPosition==0 ||
                    shelf.hasFocus() && shelf.atTop() || side.hasFocus() && side.focusIndex==0) ||
                key==KeyEvent.KEYCODE_DPAD_RIGHT && list.hasFocus() && vodGroups.isEmpty()
            )) return screen.requestFocus()
        }

        if (!full && list.hasFocus() && guide.visibility == View.VISIBLE) {
            if (key == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (down && event.repeatCount == 0) guide.forward()
                return true
            }
            if (down && key == KeyEvent.KEYCODE_DPAD_LEFT && guide.rewind()) return true
        }
        if (full && drawer.visibility == View.VISIBLE) drawer.resetIdleTimer()
        if (key == KeyEvent.KEYCODE_BACK) {
            if (!down && !event.isCanceled) back()
            return true
        }
        if (full && current?.live == true) {
            val opened = drawer.visibility == View.VISIBLE
            when (key) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    if (down && event.repeatCount == 0) {
                        if (opened) drawer.confirm()
                        else openGrouped(false)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT -> {
                    if (down && event.repeatCount == 0) {
                        when {
                            !opened -> revealLive()
                            key == KeyEvent.KEYCODE_DPAD_LEFT -> when (level) {
                                Level.CHANNELS -> showGroups()
                                Level.GROUPS -> if (overlayPanel?.up() != true) sourceMenu()
                                Level.SOURCES -> drawer.hide()
                            }
                            level == Level.CHANNELS -> drawer.hide()
                            level == Level.GROUPS && overlayPanel != null -> overlayPanel?.right()
                            else -> drawer.confirm()
                        }
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (opened) return super.dispatchKeyEvent(event)
                    if (dates.expired(active)) { if (down) sourceMenu(); return true }
                    if (down && event.repeatCount == 0) openGrouped(key==KeyEvent.KEYCODE_DPAD_DOWN)
                    return true
                }
            }
        }
        if (full && key in listOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_DPAD_CENTER,KeyEvent.KEYCODE_ENTER,KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)) {
            val p = engine ?: return true
            if (down && event.repeatCount == 0) when (key) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (current?.live == false) p.seekBack()
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (current?.live == false) p.seekForward()
                else -> if (p.playWhenReady) p.pause() else p.play()
            }
            return true
        }
        if (!full && vodTree!=null && down &&
            (key==KeyEvent.KEYCODE_DPAD_LEFT || key==KeyEvent.KEYCODE_DPAD_RIGHT) && shelf.arrow(key)) return true
        if (!full && (sidePanel != null || vodTree!=null)) {

            if (side.hasFocus() && key in listOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)) {
                if (down && event.repeatCount == 0) when (key) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> if (sidePanel?.up() != true && !categoryUp()) returnToMenu()
                    KeyEvent.KEYCODE_DPAD_RIGHT -> if(vodTree!=null) selectCategory(true,true) else sidePanel?.right()
                    else -> side.confirm()
                }
                return true
            }
            if (list.hasFocus() && key == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (down && event.repeatCount == 0) { sidePanel?.show(group); side.focusList() }
                return true
            }
        }
        if (!full && down && key == KeyEvent.KEYCODE_DPAD_LEFT && list.hasFocus()) {
            buttons[page].requestFocus()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        root.post(expiryTick)
        if (!startedOnce || resumeOnReturn) restoreLive()
        startedOnce = true
        resumeOnReturn = false
    }
    override fun onStop() {
        sourceDialog?.dismiss()

        restoreTicket++
        root.removeCallbacks(followMenu)
        root.removeCallbacks(hideChannel)
        root.removeCallbacks(expiryTick)
        resumeOnReturn = current?.live == true && firstFrame && currentOwner.isNotEmpty()
        stop()
        guide.clear()
        super.onStop()
    }
    override fun onDestroy() {
        lookupDialog?.dismiss()
        lan?.close()
        manager.close()
        revision++
        request?.cancel(true)
        side.removeCallbacks(loadGroup)
        stationArt.close()
        savedArt.close()
        band.close();dashboard.close()
        shelf.close()
        io.shutdownNow()
        liveBrowser.release()
        guide.release()
        dates.close()
        catalogIo.execute { catalogs.close() }
        catalogIo.shutdown()
        stop()
        super.onDestroy()
    }
}

