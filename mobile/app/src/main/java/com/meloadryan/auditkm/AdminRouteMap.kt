package com.meloadryan.auditkm

import android.content.Intent
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONArray
import org.json.JSONObject

@Composable
internal fun AdminStreetMap(
    track: List<AuditPosition>,
    stops: List<AuditPosition>,
    reference: List<List<AuditPosition>>,
    divergent: List<AuditPosition>,
    cursor: Int,
    showStops: Boolean,
    showReference: Boolean,
    showDivergent: Boolean,
    stopLabels: List<String> = emptyList()
) {
    val html = remember(track, stops, reference, divergent, stopLabels) {
        routeMapHtml(track, stops, reference, divergent, stopLabels)
    }
    val render = rememberUpdatedState(
        JSONObject().put("cursor", cursor).put("stops", showStops)
            .put("reference", showReference).put("divergent", showDivergent).toString()
    )
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(310.dp),
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String?) {
                        view.evaluateJavascript("window.auditRender && window.auditRender(${render.value})", null)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (request.url.scheme == "https") {
                            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                        }
                        return true
                    }
                }
                tag = html
                loadDataWithBaseURL("https://auditkm.local/", html, "text/html", "UTF-8", null)
            }
        },
        update = { view ->
            if (view.tag != html) {
                view.tag = html
                view.loadDataWithBaseURL("https://auditkm.local/", html, "text/html", "UTF-8", null)
            } else {
                view.evaluateJavascript("window.auditRender && window.auditRender(${render.value})", null)
            }
        },
        onReset = null,
        onRelease = { view -> view.stopLoading(); view.destroy() }
    )
}

private fun List<AuditPosition>.coordinates(): JSONArray = JSONArray().also { array ->
    forEach { point ->
        array.put(JSONArray().put(point.latitude).put(point.longitude)
            .put(point.timestamp?.toEpochMilli() ?: JSONObject.NULL))
    }
}

private fun routeMapHtml(
    track: List<AuditPosition>,
    stops: List<AuditPosition>,
    reference: List<List<AuditPosition>>,
    divergent: List<AuditPosition>,
    stopLabels: List<String>
): String {
    val references = JSONArray().also { array -> reference.forEach { array.put(it.coordinates()) } }
    val data = JSONObject().put("track", track.coordinates()).put("stops", stops.coordinates())
        .put("reference", references).put("divergent", divergent.coordinates()).put("stopLabels", JSONArray(stopLabels))
    return """
        <!doctype html><html lang="pt-BR"><head>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
        <style>
        html,body,#map{height:100%;margin:0;background:#e7eef4;font-family:Arial,sans-serif}
        #message{position:absolute;z-index:1000;top:8px;left:48px;right:8px;background:white;padding:8px;border-radius:8px;font-size:12px;color:#102b49}
        </style></head><body><div id="map" role="region" aria-label="Percurso GPS da viagem"></div>
        <div id="message">Carregando mapa de ruas…</div>
        <script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
        <script>
        (function(){
          const message=document.getElementById('message');
          if(typeof L==='undefined'){
            message.textContent='Não foi possível carregar o mapa. Verifique a conexão com a internet.';
            return;
          }
          const data=$data;
          if(!data.track.length){message.textContent="Nenhum ponto GPS disponível nesta viagem.";return;}
          const map=L.map('map',{scrollWheelZoom:false,preferCanvas:true});
          L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{
            maxZoom:19,
            attribution:'&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a>'
          }).on('tileerror',function(){
            message.textContent='Alguns mapas não carregaram. Os pontos recebidos continuam visíveis.';
            message.style.display='block';
          }).addTo(map);
          const received=L.layerGroup().addTo(map);
          const references=L.layerGroup().addTo(map);
          const stops=L.layerGroup().addTo(map);
          const deviations=L.layerGroup().addTo(map);
          const position=L.circleMarker(data.track[0].slice(0,2),{radius:8,color:'#ffffff',weight:2,fillColor:'#102b49',fillOpacity:1}).addTo(map);
          let referencePath=[];
          function flushReference(){
            if(referencePath.length>1)L.polyline(referencePath.map(p=>p.slice(0,2)),{color:'#526b8d',weight:4,dashArray:'8 6'}).addTo(references);
          }
          data.reference.forEach(function(segment){
            if(segment.length<2)return;
            const previous=referencePath[referencePath.length-1],first=segment[0];
            if(previous&&previous[0]===first[0]&&previous[1]===first[1]&&previous[2]===first[2]){
              referencePath.push(...segment.slice(1));
            }else{flushReference();referencePath=segment.slice();}
          });
          flushReference();
          data.stops.forEach(function(point,index){
            const label=document.createElement('span');
            label.textContent=data.stopLabels[index]||('Parada ou permanência '+(index+1));
            L.marker(point.slice(0,2),{icon:L.divIcon({className:'stop-number',html:'<span style="display:block;width:24px;height:24px;line-height:24px;text-align:center;border-radius:50%;background:#a4560c;color:white;border:2px solid white;font-weight:bold">'+(index+1)+'</span>',iconSize:[28,28],iconAnchor:[14,14]})})
              .bindTooltip(label).addTo(stops);
          });
          data.divergent.forEach(function(point){
            L.circleMarker(point.slice(0,2),{radius:4,color:'#a4560c',fillOpacity:1}).addTo(deviations);
          });
          const coordinates=data.track.map(p=>p.slice(0,2)).concat(data.reference.flat().map(p=>p.slice(0,2)));
          const bounds=L.latLngBounds(coordinates);
          if(bounds.isValid())map.fitBounds(bounds,{padding:[25,25],maxZoom:17});
          function toggle(layer,visible){if(visible){if(!map.hasLayer(layer))map.addLayer(layer)}else map.removeLayer(layer)}
          let renderedIndex=0,activeSegment=[data.track[0].slice(0,2)],activeLine=null;
          window.auditRender=function(options){
            const index=Math.max(0,Math.min(data.track.length-1,options.cursor));
            if(index<renderedIndex){
              received.clearLayers();renderedIndex=0;
              activeSegment=[data.track[0].slice(0,2)];activeLine=null;
            }
            for(let i=renderedIndex+1;i<=index;i++){
              const a=data.track[i-1],b=data.track[i];
              const gap=a[2]!==null&&b[2]!==null?b[2]-a[2]:0;
              if(gap>0&&gap<=60000){activeSegment.push(b.slice(0,2));}
              else{
                if(activeLine)activeLine.setLatLngs(activeSegment);
                else if(activeSegment.length>1)L.polyline(activeSegment,{color:'#087a72',weight:4}).addTo(received);
                activeSegment=[b.slice(0,2)];activeLine=null;
              }
            }
            if(index!==renderedIndex&&activeSegment.length>1){
              if(activeLine)activeLine.setLatLngs(activeSegment);
              else activeLine=L.polyline(activeSegment,{color:'#087a72',weight:4}).addTo(received);
            }
            renderedIndex=index;
            position.setLatLng(data.track[index].slice(0,2));
            toggle(stops,options.stops);toggle(references,options.reference);toggle(deviations,options.divergent);
          };
          message.style.display='none';
          window.auditRender({cursor:data.track.length-1,stops:true,reference:true,divergent:true});
        })();
        </script></body></html>
    """.trimIndent()
}
