const http=require('node:http'),fs=require('node:fs')
const clip=fs.readFileSync(require('node:path').join(__dirname,'../app/src/main/assets/test.webm'));
const server=http.createServer((req,res)=>{
const u=new URL(req.url,'http://127.0.0.1:18082'),a=u.searchParams.get('action');
console.log(a || 'media')
if(u.pathname==='/demo.m3u')return res.end('#EXTM3U\n#EXTINF:-1 group-title="演示",测试频道\nhttp://127.0.0.1:18082/demo.webm\n')
if(a){
const rows={get_live_streams:[{name:'演示直播',stream_id:42,category_id:'1'}],get_vod_streams:[{name:'演示电影',stream_id:1,category_id:1,container_extension:'webm'}],get_series:[{name:'演示剧集',series_id:2,category_id:1}],get_series_info:{episodes:{'1':[{id:'123',episode_num:1,title:'演示单集',container_extension:'webm'}]}}}
return res.end(JSON.stringify(rows[a]||[{category_id:'1',category_name:'测试分组'}]))
}
const start=Number(req.headers.range?.match(/bytes=(\d+)/)?.[1]||0)
res.setHeader('Content-Type','video/webm');res.setHeader('Accept-Ranges','bytes')
if(start){res.statusCode=206;res.setHeader('Content-Range','bytes '+start+'-'+(clip.length-1)+'/'+clip.length)}
res.end(clip.subarray(start))
})
server.listen(18082,'127.0.0.1')
