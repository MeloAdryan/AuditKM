package com.meloadryan.auditkm

import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

/** Visualiza a posição salva pelo serviço existente. Não inicia outra coleta. */
@Composable
internal fun LiveTripMap(tracking: TrackingState, isLive: Boolean = true) {
    val latitude = tracking.latitude
    val longitude = tracking.longitude
    val valid = latitude != null && longitude != null && latitude.isFinite() &&
        longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0
    val payload = if (valid) JSONObject()
        .put("lat", latitude).put("lon", longitude).put("active", isLive)
        .put("accuracy", tracking.accuracyMeters?.takeIf { it.isFinite() && it >= 0f } ?: JSONObject.NULL)
        .put("time", tracking.lastRecordedAt?.toEpochMilli() ?: JSONObject.NULL).toString() else "null"
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(300.dp),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.userAgentString = settings.userAgentString + " AuditKM/1.0"
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        val current = view.tag as? String ?: "null"
                        view.evaluateJavascript("window.updatePosition && window.updatePosition($current)", null)
                    }
                }
                tag = payload
                loadDataWithBaseURL("https://auditkm.local/", liveMapHtml, "text/html", "UTF-8", null)
            }
        },
        update = { view ->
            view.tag = payload
            view.evaluateJavascript("window.updatePosition && window.updatePosition($payload)", null)
        },
        onReset = null,
        onRelease = { view -> view.stopLoading(); view.destroy() }
    )
}

private val liveMapHtml = """
<!doctype html><html lang="pt-BR"><head>
<meta name="viewport" content="width=device-width,initial-scale=1">
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
<style>html,body,#map{height:100%;margin:0;font:13px sans-serif;background:#eef3f8}#status{position:absolute;top:8px;left:50px;right:8px;z-index:1000;background:white;padding:8px;border-radius:8px}button{position:absolute;bottom:28px;right:8px;z-index:1000;padding:12px;background:#102e4d;color:white;border:0;border-radius:8px}</style>
</head><body><div id="map"></div><div id="status">Aguardando posição do Android…</div><button id="center">Minha posição</button>
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script><script>
(function(){
const status=document.getElementById('status');
if(typeof L==='undefined'){status.textContent='Mapa indisponível. A coleta funciona independentemente do mapa.';return;}
const map=L.map('map').setView([-9.9747,-67.8100],13);
L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>'}).addTo(map);
let point=null,circle=null,last=null,first=true;
function refresh(){
 if(!last)return;
 const age=last.time===null?null:Math.max(0,(Date.now()-last.time)/1000);
 const stale=last.active===false||age===null||age>60;
 const color=stale?'#758295':'#087bea';
 point.setStyle({fillColor:color});if(circle)circle.setStyle({color:color});
 status.textContent=(stale?'Última posição conhecida':'Posição recente')+' · precisão '+(last.accuracy===null?'não informada':Math.round(last.accuracy)+' m')+(age===null?'':' · há '+Math.floor(age)+' s');
}
window.updatePosition=function(value){
 if(!value){status.textContent='Aguardando posição do Android…';return;}
 last=value;const xy=[value.lat,value.lon];
 if(!point)point=L.circleMarker(xy,{radius:9,color:'white',weight:3,fillColor:'#087bea',fillOpacity:1}).addTo(map);else point.setLatLng(xy);
 if(value.accuracy!==null){
  if(!circle)circle=L.circle(xy,{radius:value.accuracy,color:'#087bea',weight:1,fillOpacity:0.12}).addTo(map);
  else circle.setLatLng(xy).setRadius(value.accuracy);
 }else if(circle){map.removeLayer(circle);circle=null;}
 if(first){map.setView(xy,16);first=false;}refresh();
};
document.getElementById('center').onclick=function(){if(last)map.setView([last.lat,last.lon],16);};
setInterval(refresh,1000);
})();</script></body></html>
""".trimIndent()
