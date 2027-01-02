package tv.flowlight.android

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player

/** One recovery controller per live tune. All calls run on the player's main looper. */
internal class LiveRecovery(
    private val player:Player,
    private val current:()->Boolean,
    private val message:(String?)->Unit
) {
    private val handler=Handler(Looper.getMainLooper())
    private val delays=longArrayOf(1000,2000,4000,8000)
    private var attempts=0
    private var pending=false
    var exhausted=false
        private set
    private val stable=Runnable {
        if(current() && player.isPlaying) attempts=0
    }
    private val stalled=Runnable {
        if(current() && player.playWhenReady && player.playbackState==Player.STATE_BUFFERING)
            schedule("缓冲超时")
    }
    private val reconnect=Runnable {
        pending=false
        if(current() && player.playWhenReady && !player.isPlaying){
            // A fresh MediaSource drops the ended timeline and starts at the live edge.
            val media=player.currentMediaItem ?: return@Runnable
            Log.i("FlowRecovery","reopen attempt=$attempts")
            player.setMediaItem(media,true)
            player.prepare()
        }
    }
    fun state(state:Int){
        if(!current())return
        handler.removeCallbacks(stalled)
        when(state){
            Player.STATE_ENDED -> schedule("直播流中断")
            Player.STATE_BUFFERING -> if(player.playWhenReady) handler.postDelayed(stalled,20000)
        }
    }
    fun playing(on:Boolean){
        handler.removeCallbacks(stable)
        if(!current() || !on)return
        handler.removeCallbacks(reconnect)
        pending=false
        if(attempts>0){
            Log.i("FlowRecovery","resumed attempt=$attempts")
            message(null)
            handler.postDelayed(stable,6000)
        }
    }
    fun error(error:PlaybackException,status:Int?):Boolean{
        val retry=if(status!=null) status in listOf(408,500,502,503,504)
            else error.errorCode in listOf(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
                PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
                PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW,PlaybackException.ERROR_CODE_TIMEOUT)
        if(!retry){cancel();message(null);return false}
        return schedule("连接中断")
    }
    private fun schedule(reason:String):Boolean{
        if(!current() || !player.playWhenReady)return false
        if(pending || exhausted)return true
        handler.removeCallbacks(stable)
        handler.removeCallbacks(stalled)
        if(attempts>=delays.size){
            exhausted=true
            Log.w("FlowRecovery","retry limit reached")
            if(player.playbackState==Player.STATE_BUFFERING)player.stop()
            message("直播连接失败，请重新选择频道或换台")
            return true
        }
        val delay=delays[attempts++]
        pending=true
        Log.i("FlowRecovery","$reason retry=$attempts delay=$delay")
        message("$reason，"+delay/1000+" 秒后重连  ·  "+attempts+"/"+delays.size)
        handler.postDelayed(reconnect,delay)
        return true
    }
    fun cancel(){
        handler.removeCallbacksAndMessages(null)
        pending=false
    }
}
