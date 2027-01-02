package tv.flowlight.android
import android.app.*
import android.net.Uri
import android.text.InputType
import android.view.*
import android.widget.*

/** No credentials leave this dialog until the final, explicit import. */
internal class M3uSetup(private val activity:Activity,private val save:(Source)->Boolean){
    private val pane=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(px(40),px(14),px(40),px(26))}
    private val dialog=AlertDialog.Builder(activity,android.R.style.Theme_Material_Dialog_Alert)
        .setView(pane).setNegativeButton("取消",null).setNeutralButton("上一步",null).setPositiveButton("下一步",null).create()
    private val fields=listOf("服务器或播放列表 URL","用户名","密码","EPG 链接（可选）").mapIndexed{i,h->
        EditText(activity).apply{
            hint=h;isSaveEnabled=false;setSingleLine()
            importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or when(i){
                0,3->InputType.TYPE_TEXT_VARIATION_URI
                2->InputType.TYPE_TEXT_VARIATION_PASSWORD
                else->InputType.TYPE_TEXT_VARIATION_NORMAL
            }
            imeOptions=android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        }
    }
    private val http=CheckBox(activity).apply{text="允许 HTTP 明文传输账号和内容"}
    private var step=0
    private fun draw(){
        dialog.setTitle("添加 M3U    ·    "+(step+1)+" / 4")
        pane.removeAllViews()
        pane.put(pane.copyLine(listOf("输入服务器地址，或包含账号参数的 M3U 地址","用户名将作为 username 参数","密码将作为 password 参数","输入 XMLTV 或 XMLTV.GZ 地址，留空使用内置节目单")[step],20),-1,62)
        pane.put(fields[step],-1,86)
        if(step==0)pane.put(http,-1,70)
        dialog.getButton(-3).visibility=if(step==0)View.GONE else View.VISIBLE
        dialog.getButton(-1).text=if(step==3)"导入" else "下一步"
        fields[step].requestFocus()
    }
    private fun address():Uri{
        val u=Uri.parse(fields[0].text.toString().trim())
        require(!u.host.isNullOrBlank() && u.userInfo==null && u.scheme in listOf("http","https"))
        require(u.scheme!="http"||http.isChecked)
        return u
    }
    private fun next(){
        val field=fields[step]
        if(step!=3 && field.text.isBlank()){field.error="请填写此项";return}
        val u=runCatching{address()}.getOrNull()
        if(u==null){fields[0].error="检查 URL 或 HTTP 授权";return}
        if(step<3){step++;draw();return}
        val guides=runCatching{RegionalGuide.custom(field.text.toString(),http.isChecked)}.getOrElse{field.error="请检查 EPG 地址和 HTTP 授权";return}
        val source=runCatching{
            val b=u.buildUpon().clearQuery().fragment(null)
            val base=u.path.isNullOrEmpty()||u.path=="/"||u.path!!.endsWith("/")||u.lastPathSegment=="player_api.php"
            if(base)b.path(u.path.orEmpty().removeSuffix("player_api.php").trimEnd('/')+"/get.php")
            for(k in u.queryParameterNames)if(k.lowercase() !in listOf("username","password"))
                for(v in u.getQueryParameters(k))b.appendQueryParameter(k,v)
            b.appendQueryParameter("username",fields[1].text.toString().trim())
                .appendQueryParameter("password",fields[2].text.toString())
            if((base||u.lastPathSegment=="get.php") && "type" !in u.queryParameterNames)b.appendQueryParameter("type","m3u_plus")
            Source.fromConfig(Source.parse(b.build().toString(),http.isChecked,true).config().put("guides",guides))
        }.getOrNull()
        if(source==null)field.error="无法生成播放列表地址，请检查 URL"
        else if(save(source))dialog.dismiss()
    }
    fun show(){
        dialog.setOnShowListener{
            dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            dialog.getButton(-3).setOnClickListener{if(step>0){step--;draw()}}
            dialog.getButton(-1).setOnClickListener{next()}
            draw()
        }
        dialog.setOnDismissListener{fields.forEach{it.text.clear()}}
        dialog.show()
    }
}
