package tv.flowlight.android
import android.app.*
import android.graphics.*
import android.graphics.drawable.*
import android.text.*
import android.view.*
import android.widget.*

internal class TvSearch(
    private val owner:Activity,private val scope:Int,private val sources:Map<Int,Source>,
    private val history:List<String>,private val load:(Int,Source)->List<Entry>,
    private val playerView:androidx.media3.ui.PlayerView?,
    private val choose:(Int,Source,Entry,List<Entry>,String)->Unit
):Dialog(owner,android.R.style.Theme_Material_NoActionBar_Fullscreen){
    private val root=LinearLayout(owner)
    private val input=EditText(owner)
    private val result=LinearLayout(owner)
    private val count=root.copyLine("搜索结果",24,true)
    private val images=PosterLoader()
    private val titles=listOf("全域搜索","直播","电影","剧集")
    private val pool=java.util.concurrent.Executors.newFixedThreadPool(2)
    private val data=mutableMapOf<Int,List<Entry>>()
    private val errors=mutableSetOf<Int>()
    private var offset=0
    private var tab=scope
    private var closed=false
    private var focusResults=false
    private var started=false
    private var firstCard:View?=null
    private val mini=androidx.media3.ui.PlayerView(owner).apply{useController=false;isFocusable=false;isClickable=true}
    private val original=playerView?.player
    private val tabs=LinearLayout(owner)
    private val transliterator by lazy{android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII; Lower()")}
    private val aliases=mutableMapOf<String,String>()
    private fun alias(t:String):String=aliases.getOrPut(t){
        val words=runCatching{transliterator.transliterate(t)}.getOrDefault(t).split(" ")
        words.joinToString("")+" "+words.joinToString(""){it.take(1)}
    }
    private fun start(){
        if(started)return
        started=true
        sources.forEach{(type,src)->
            pool.submit{
                val items=runCatching{load(type,src)}.getOrNull()
                root.post{
                    if(!closed){
                        if(items==null)errors.add(type) else data[type]=items
                        root.removeCallbacks(render);root.post(render)
                    }
                }
            }
        }
    }
    private val render:Runnable=Runnable{paint()}
    private fun paint(){
        val q=input.text.toString().trim().lowercase()
        if(q.isNotEmpty() || scope!=0)start()
        val results=data.mapValues{(_,items)->
            if(q.isEmpty())items else items.filterIndexed{i,e->e.title.contains(q,true) ||
                (i<300 && q.first() in 'a'..'z' && e.title.any{it.code in 0x4e00..0x9fff} && alias(e.title).contains(q))}
        }
        val types=sources.keys.sorted().filter{tab==0||tab==it}
        val loading=types.any{it !in data && it !in errors}
        val total=types.sumOf{results[it]?.size?:0}
        val failed=types.filter{it in errors}.joinToString("、"){titles[it]}
        count.text=when{
            !started->"输入关键词，同时搜索直播、电影和剧集"
            total==0 && loading->"正在读取目录…"
            total==0->"未找到相关内容"
            else->"搜索结果    "+total+(if(loading)"    ·    加载中" else "")
        }+if(failed.isNotBlank())"    "+failed+"加载失败" else ""
        val hasFocus=result.hasFocus()
        images.cancel();result.removeAllViews();firstCard=null
        val hits=mutableListOf<Pair<Int,Entry>>()
        val nonEmpty=types.filter{!results[it].isNullOrEmpty()}
        if(nonEmpty.isNotEmpty()){
            var i=0
            while(hits.size<offset+8 && i<total){
                nonEmpty.forEach{type->results[type]?.getOrNull(i)?.let{hits.add(type to it)}}
                i++
            }
        }
        hits.drop(offset).take(8).chunked(4).forEach{batch->
            val row=LinearLayout(owner)
            batch.forEach{(type,e)->
                val source=sources.getValue(type)
                val cell=LinearLayout(owner).apply{orientation=LinearLayout.VERTICAL}
                val card=root.landscape(e,source,images,194,164,type==1,true){
                    if(original!=null && mini.player===original)androidx.media3.ui.PlayerView.switchTargetView(original,mini,playerView)
                    dismiss();choose(type,source,e,if(type==1)data.getValue(type) else results.getValue(type),q)
                }
                if(firstCard==null)firstCard=card
                card.addView(root.copyLine(titles[type],16,true).apply{gravity=Gravity.CENTER;background=glass(0xc409111c.toInt(),9)},FrameLayout.LayoutParams(root.px(55),root.px(30)).apply{topMargin=root.px(6);leftMargin=root.px(6)})
                cell.put(card,194,164)
                cell.put(root.copyLine(cleanTitle(e.title),18),194,40)
                row.put(cell,194,211,if(row.childCount>0)18 else 0)
            }
            result.put(row,-1,211,0,7)
        }
        if(total>8){
            val pager=LinearLayout(owner)
            if(offset>0)pager.put(root.pill("‹ 上一页"){offset-=8;focusResults=true;paint()},-2,46)
            pager.put(root.copyLine("   "+(offset/8+1)+" / "+((total+7)/8)+"   ",18),-2,46)
            if(total>offset+8)pager.put(root.pill("下一页 ›"){offset+=8;focusResults=true;paint()},-2,46)
            result.put(pager,-1,50,0,4)
        }
        if((focusResults||hasFocus)&&firstCard!=null){focusResults=false;firstCard?.requestFocusFromTouch()}
    }
    private fun run(q:String){if(q.isNotBlank()){focusResults=true;paint()}}
    private fun update(q:String){input.setText(q);input.setSelection(q.length)}


    init{
        root.orientation=LinearLayout.VERTICAL
        root.background=GradientDrawable(GradientDrawable.Orientation.TL_BR,intArrayOf(0xff283549.toInt(),0xff11141f.toInt(),0xff08090d.toInt()))
        root.setPadding(root.px(72),root.px(46),root.px(68),0)
        val bar=LinearLayout(owner).apply{gravity=Gravity.CENTER_VERTICAL}
        bar.put(root.pill("‹   返回"){dismiss()},-2,50)
        bar.put(root.copyLine(if(scope==0)titles[0] else "搜索"+titles[scope],37,true),770,54,26)
        if(original!=null){
            bar.addView(View(owner),LinearLayout.LayoutParams(0,1,1f))
            mini.background=mini.glass(r=16);mini.clipToOutline=true
            bar.put(mini,256,144)
            mini.setOnClickListener{dismiss();playerView?.parent?.let{(it as? View)?.performClick()}}
        }else bar.put(root.copyLine(if(scope==0)"直播   /   电影   /   剧集" else sources[scope]?.label.orEmpty(),19).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL;alpha=.72f},-1,54)
        root.put(bar,-1,if(original!=null)158 else 65)
        val main=LinearLayout(owner)
        val keys=LinearLayout(owner).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
        input.apply{
            hint=if(scope==0)"搜索频道、电影和剧集" else if(scope==1)"搜索频道名称" else "搜索"+titles[scope]+"名称"
            setSingleLine();setTextColor(Color.WHITE);setHintTextColor(0x99ffffff.toInt());setTextSize(0,px(24).toFloat())
            setPadding(px(20),0,px(18),0);background=glass(0x11ffffff,20,0x55ffffff,2)
            setOnFocusChangeListener{_,on->background=glass(0x11ffffff,20,if(on)Color.WHITE else 0x55ffffff,2)}
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener{_,_,_->run(text.toString());true}
            addTextChangedListener(object:TextWatcher{
                override fun beforeTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
                override fun onTextChanged(s:CharSequence?,a:Int,b:Int,c:Int){}
                override fun afterTextChanged(s:Editable?){offset=0;focusResults=false;root.removeCallbacks(render);root.postDelayed(render,220)}
            })
        }
        keys.put(input,545,72)
        var first:View?=null
        for(line in "ABCDEFGHIJKLMNOPQRSTUVWXYZ1234567890".chunked(6).map{it.map{c->c.toString()}}+listOf(listOf("⌫ 退格","空格","清空","搜索"))){
            val row=LinearLayout(owner)
            for(k in line){
                val b=root.pill(k){
                    val q=input.text.toString()
                    when(k){"⌫ 退格"->update(q.dropLast(1));"空格"->update(q+" ");"清空"->update("");"搜索"->run(q);else->update(q+k)}
                }
                b.setPadding(0,0,0,0)
                b.background=b.glass(if(k=="搜索")0xff4268a7.toInt() else 0x18ffffff,13)
                if(first==null)first=b
                row.put(b,if(line.size==6)83 else 129,56,if(row.childCount>0)9 else 0)
            }
            keys.put(row,-1,56,0,if(keys.childCount==1)22 else 10)
        }
        keys.put(root.copyLine("输入关键词，或使用系统输入法",19).apply{alpha=.72f},-1,65)
        main.put(keys,552,-1)
        val right=LinearLayout(owner).apply{orientation=LinearLayout.VERTICAL;clipChildren=false}
        if(scope==0){
            for(i in 0..3)if(i==0||i in sources)tabs.put(root.pill(if(i==0)"全部" else titles[i]){
                tab=i;offset=0;paint()
                for(j in 0 until tabs.childCount)tabs.getChildAt(j).foreground=if(tabs.getChildAt(j).tag==i)root.glass(0,35,Color.WHITE,2)else null
            }.apply{tag=i},-2,50,9)
        }else{
            for(term in history.take(4))tabs.put(root.pill(term){update(term)}.apply{maxWidth=px(190)},-2,48,10)
        }
        if(tabs.childCount>0)right.put(tabs,-1,60)
        right.put(count,-1,52,0,8)
        result.orientation=LinearLayout.VERTICAL;right.put(result,-1,-1)
        main.put(right,-1,-1,60)
        root.put(main,-1,680,0,22)

        setContentView(root)
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        setOnShowListener{if(original!=null)androidx.media3.ui.PlayerView.switchTargetView(original,playerView,mini);first?.requestFocusFromTouch();root.post(render)}
        setOnDismissListener{closed=true;pool.shutdownNow();root.removeCallbacks(render);images.close();if(original!=null && mini.player===original && playerView?.player==null)androidx.media3.ui.PlayerView.switchTargetView(original,mini,playerView)}
    }
    override fun dispatchKeyEvent(e:KeyEvent):Boolean{
        if(!input.hasFocus() && e.action==KeyEvent.ACTION_DOWN){
            if(e.keyCode==KeyEvent.KEYCODE_DEL){update(input.text.toString().dropLast(1));return true}
            if(e.unicodeChar>=32){update(input.text.toString()+e.unicodeChar.toChar());return true}
        }
        return super.dispatchKeyEvent(e)
    }
}
