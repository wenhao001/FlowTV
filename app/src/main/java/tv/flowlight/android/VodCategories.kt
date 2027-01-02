package tv.flowlight.android

import android.app.Activity
import android.app.AlertDialog
import android.view.*
import android.widget.*

internal class VodCategories(private val host:Activity,source:Source,private val choices:List<Entry>,initial:Entry,private val choose:(Entry)->Unit){
    private val prefs=host.getSharedPreferences("vod_categories",0)
    private val key=source.key+".split"
    private var selected=initial
    private val all=choices.lastOrNull{it.meta.isBlank()}?:choices.first()
    private val paths=choices.associateBy{it.meta}
    private val expanded=mutableSetOf<String>()
    private fun tree()=GroupTree(paths.keys.filter{it.isNotEmpty()}.associateWith{1},prefs.getString(key,"vodAuto")!!.let{if(it in listOf("|","-","/","›","："))"multi:"+it else it},expanded,true)
    private var tree=tree()
    private fun caption()=if(selected.meta.isBlank())"全部分类  ▾" else (tree.leaf(selected.meta).takeIf{it.raw!=""}?.name?:selected.title)+"  ▾"
    fun button(parent:View):TextView=parent.pill(caption()){}.apply{maxWidth=px(265);setOnClickListener{show(this)}}
    private fun show(anchor:TextView){
        val popup=ListPopupWindow(host)
        popup.anchorView=anchor;popup.width=anchor.px(420);popup.isModal=true
        popup.setBackgroundDrawable(anchor.glass(0xff20232c.toInt(),22))
        tree.reveal(selected.meta)
        var nodes=tree.visible().dropLast(1)
        val adapter=object:BaseAdapter(){
            override fun getCount()=nodes.size+1
            override fun getItem(i:Int)=nodes.getOrNull(i-1)
            override fun getItemId(i:Int)=i.toLong()
            override fun getView(i:Int,old:View?,parent:ViewGroup):View{
                val n=getItem(i)
                val label=when{
                    n==null->"分隔符设置    ›"
                    n.raw==""->"全部分类"
                    else->tree.label(n)
                }
                return anchor.copyLine((if(n?.raw==selected.meta)"✓  " else "    ")+label,22,true).apply{
                    layoutParams=AbsListView.LayoutParams(-1,px(60))
                    setPadding(px(14+(n?.depth?:0)*12),0,px(12),0)
                    setTextColor(android.content.res.ColorStateList(arrayOf(intArrayOf(android.R.attr.state_selected),intArrayOf()),intArrayOf(android.graphics.Color.BLACK,android.graphics.Color.WHITE)))
                    background=android.graphics.drawable.StateListDrawable().apply{addState(intArrayOf(android.R.attr.state_selected),anchor.glass(android.graphics.Color.WHITE,15))}
                }
            }
        }
        fun select(node:GroupTree.Node){
            nodes=tree.visible().dropLast(1);adapter.notifyDataSetChanged()
            popup.setSelection(nodes.indexOf(node)+1)
        }
        popup.setAdapter(adapter)
        popup.setOnItemClickListener{_,_,i,_->
            val n=adapter.getItem(i)
            when{
                n==null->{popup.dismiss();settings(anchor)}
                n.raw==null->select(tree.enter(n,false))
                else->{
                    selected=paths[n.raw]?:all
                    anchor.text=caption()
                    popup.dismiss()
                    choose(selected)
                }
            }
        }
        popup.show()
        popup.setSelection(nodes.indexOf(tree.leaf(selected.meta))+1)
        popup.listView?.setOnKeyListener{_,code,e->
            val n=adapter.getItem(popup.selectedItemPosition)
            if(e.action!=KeyEvent.ACTION_DOWN || n==null)false
            else when(code){
                KeyEvent.KEYCODE_DPAD_RIGHT->if(n.children.isEmpty())false else{select(tree.enter(n,true));true}
                KeyEvent.KEYCODE_DPAD_LEFT->{tree.up(n)?.let{select(it)}?:popup.dismiss();true}
                else->false
            }
        }
    }
    private fun settings(anchor:TextView){
        val values=listOf("vodAuto","","|","-","/","›","：")
        val current=prefs.getString(key,"vodAuto").orEmpty()
        fun save(value:String){
            prefs.edit().putString(key,value).apply()
            expanded.clear();tree=tree();anchor.text=caption()
            anchor.post{if(anchor.isShown)show(anchor)}
        }
        AlertDialog.Builder(host).setTitle("电影和剧集分类 · 当前片源")
            .setSingleChoiceItems(arrayOf("自动识别  |  ›  >  和带空格的短横线","保留原名","竖线  |","短横线  -","斜线  /","箭头  ›","冒号  ：","自定义分隔符"),values.indexOf(current).let{if(it<0)values.size else it}){d,i->
                d.dismiss()
                if(i<values.size)save(values[i]) else{
                    val input=EditText(host).apply{hint="多个符号用空格隔开，如 | - /";if(current.startsWith("multi:"))setText(current.removePrefix("multi:"))}
                    AlertDialog.Builder(host).setTitle("自定义分隔符").setView(input).setNegativeButton("取消",null)
                        .setPositiveButton("保存"){_,_->input.text.toString().trim().take(64).takeIf{it.isNotEmpty()}?.let{save("multi:"+it)}}.show()
                }
            }.setNegativeButton("取消",null).show()
    }
}
