package tv.flowlight.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import org.json.JSONArray

internal object RegionalGuide {
    val regions=listOf("大陆" to "CN","香港" to "HK","台湾" to "TW")
    private val official=listOf("央视 CCTV" to "https://tv.cctv.com/epg/","香港 TVB" to "https://programme.tvb.com/","台湾公视" to "https://schedule.pts.org.tw/")
    const val chinaBackup="https://epg.112114.xyz/pp.xml.gz"
    fun url(region:String)="https://epg.pw/xmltv/epg_$region.xml.gz"
    fun links(activity:Activity){
        val links=official+regions.map{it.first+(if(it.second=="CN")"备用 · XMLTV" else " · XMLTV") to url(it.second)}+listOf("大陆 · XMLTV" to chinaBackup)
        AlertDialog.Builder(activity).setTitle("电视台官网与第三方节目单")
            .setItems(links.map{it.first}.toTypedArray()){_,i->
                val (name,link)=links[i]
                AlertDialog.Builder(activity).setTitle(name).setMessage(link).setNegativeButton("返回",null)
                    .setNeutralButton("复制链接"){_,_->activity.getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText(name,link))}
                    .setPositiveButton("浏览器打开"){_,_->runCatching{activity.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse(link)))}.onFailure{
                        android.widget.Toast.makeText(activity,"未找到浏览器，可复制链接",android.widget.Toast.LENGTH_SHORT).show()
                    }}.show()
            }.show()
    }
    fun custom(text:String,http:Boolean):String {
        val urls=text.lines().map{it.trim()}.filter{it.isNotEmpty()}.distinct()
        require(urls.size<=8)
        urls.forEach{Source.parse(it,http,true)}
        return if(urls.isEmpty())"" else JSONArray(urls).toString()
    }
    fun lines(text:String)=runCatching{val a=JSONArray(text);List(a.length()){a.getString(it)}.joinToString("\n")}.getOrDefault(text)
    private val prefix=Regex("""^(?:(?:cn|hk|tw|china|taiwan|hong kong|中国|香港|台湾|台灣)\s*[-|:：·]+\s*)+""",RegexOption.IGNORE_CASE)
    private val resolution=Regex("""(?i)[\s-]*(?:4k|1080p|720p|fhd|uhd|hd|高清|超清|标清|頻道高清|◉)+$""")
    private val cctv=Regex("""^(?:cctv|央视|中央)0?(\d{1,2})(\+|plus|体育赛事)?""")
    private val chars="視衛臺灣聞綜藝鳳資訊華國東廣門電劇歡樂體財經學兒紀錄龍風雲麗戲無線時報".toList().zip("视卫台湾闻综艺凤资讯华国东广门电剧欢乐体财经学儿纪录龙风云丽戏无线时报".toList()).toMap()
    fun key(raw:String):String{
        val name=raw.trim().replace(prefix,"").replace(resolution,"").lowercase().map{chars[it]?:it}.filter{it.isLetterOrDigit()||it=='+'}.joinToString("")
        cctv.find(name)?.let{
            val variant=when{ "欧洲" in name -> "欧洲";"美洲" in name->"美洲";else->"" }
            return "cctv"+it.groupValues[1]+(if(it.groupValues[2].isNotEmpty())"+" else "")+variant
        }
        return when(name){
            "rthk31","rthktv31"->"港台电视31"
            "rthk32","rthktv32"->"港台电视32"
            "tvbjade","tvb翡翠台","翡翠"->"翡翠台"
            "tvbpearl","tvb明珠台","明珠"->"明珠台"
            "凤凰中文","凤凰中文台"->"凤凰卫视中文台"
            "凤凰资讯","凤凰资讯台"->"凤凰卫视资讯台"
            else->name
        }
    }
    fun region(item:Entry):String? {
        val k=key(item.title)
        val label=(item.title+" "+item.group).lowercase()
        return when{
            k.startsWith("cctv") || k.startsWith("cgtn")->"CN"
            k.startsWith("tvbs") || Regex("""台湾|台灣|臺灣|taiwan|\btw\b|民视|华视|中视|公视|三立|东森|八大|大爱|纬来""").containsMatchIn(label+" "+k)->"TW"
            Regex("""香港|hong kong|\bhk\b|翡翠|明珠台|凤凰|港台电视|tvb|viutv|rthk|有线新闻""").containsMatchIn(label+" "+k)->"HK"
            "卫视" in k || Regex("""大陆|大陸|中国|中國|china|\bcn\b|央视|北京|上海|广东|广州|深圳|浙江|湖南|江苏|福建|山东|四川|重庆|河南|天津|湖北|辽宁|安徽|吉林|黑龙江""").containsMatchIn(label+" "+k)->"CN"
            else->null
        }
    }
}
