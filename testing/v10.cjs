const fs=require('fs'),clip=fs.readFileSync(__dirname+'/../app/src/main/assets/test.webm')
const poster=fs.readFileSync(__dirname+'/../app/src/main/res/drawable-nodpi/flow_night.jpg'),base='http://127.0.0.1:18092'
const categories=['综合','体育','纪录片'].map((category_name,i)=>({category_name,category_id:String(i+1)}))
const names=['雪山之巅','城市之光','赤色荒原','蓝色星球','湖畔','远海','星空之下','地平线','在路上','向北','飞翔','夏天','日出','漫游','风起']
const rows=names.map((name,i)=>({name,stream_id:i+1,series_id:i+1,category_id:String(1+Math.floor(i/5)),cover:base+'/img/'+i,stream_icon:base+'/img/'+i,container_extension:'webm'}))
const eps=Array.from({length:12},(_,i)=>({id:String(101+i),episode_num:i+1,title:'第 '+(i+1)+' 集',season:1,container_extension:'webm'}))
require('http').createServer((req,res)=>{
 const u=new URL(req.url,base),a=u.searchParams.get('action')
 if(u.pathname.startsWith('/img/')){res.setHeader('Content-Type','image/jpeg');return res.end(poster)}
 if(u.pathname==='/player_api.php'){
 const now=Math.floor(Date.now()/1800000)*1800
 const data={get_live_streams:rows.map((r,i)=>({...r,name:['城市电视','新闻综合','国际频道','财经频道','生活频道','体育赛事','足球','篮球','网球','极限运动','自然','地理','历史','人文','探索'][i]})),get_vod_streams:rows,get_series:rows.map(r=>({...r,name:r.name+'纪事'})),get_series_info:{info:{plot:'本地演示'},episodes:{1:eps}},get_vod_info:{info:{plot:'本地演示'}},get_short_epg:{epg_listings:['晚间新闻','城市故事','今日观察','环球视野'].map((t,i)=>({start_timestamp:now+i*1800,stop_timestamp:now+(i+1)*1800,title:Buffer.from(t).toString('base64')}))}}
 return res.end(JSON.stringify(a?data[a]||categories:{user_info:{auth:1,status:'Active',exp_date:'2140000000',active_cons:'0',max_connections:'1'}}))
 }
 const start=Number(req.headers.range?.match(/bytes=(\d+)/)?.[1]||0)
 res.setHeader('Content-Type','video/webm');res.setHeader('Accept-Ranges','bytes')
 if(start){res.statusCode=206;res.setHeader('Content-Range','bytes '+start+'-'+(clip.length-1)+'/'+clip.length)}
 res.end(clip.subarray(start))
}).listen(18092,'127.0.0.1')
