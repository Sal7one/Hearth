package com.sal7one.hearth.integration

import com.sal7one.hearth.core.vision.OcrRect
import kotlinx.serialization.json.*

data class RegionOverlayFrame(val width: Int, val height: Int, val labels: List<RegionOverlayLabel>) {
    init {
        require(width in 1..2048 && height in 1..2048 && labels.size <= 64)
        require(labels.all {
            val box = it.bounds
            box.x >= 0 && box.y >= 0 && box.width in 1..width && box.height in 1..height &&
                box.x <= width - box.width && box.y <= height - box.height && it.text.length <= 12_000
        })
    }

    internal fun json() = buildJsonObject {
        put("width", width); put("height", height)
        putJsonArray("labels") {
            labels.forEach { label ->
                add(buildJsonObject {
                    put("x", label.bounds.x); put("y", label.bounds.y)
                    put("width", label.bounds.width); put("height", label.bounds.height)
                    put("text", label.text)
                })
            }
        }
    }
}

data class RegionOverlayLabel(val bounds: OcrRect, val text: String)

internal object RegionOverlayPage {
    val html = """<!doctype html><html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Hearth screen text</title>
<style>
html,body{margin:0;background:transparent;color:white;font:16px system-ui,sans-serif;overflow:hidden}
#frame{position:absolute;inset:0;margin:auto;width:min(100vw,calc(100vh * var(--aspect,1)));height:min(100vh,calc(100vw / var(--aspect,1)))}
.label{position:absolute;display:grid;place-items:center;box-sizing:border-box;padding:0 .18em;border-radius:4px;background:#101720ed;text-align:center;overflow:hidden;overflow-wrap:anywhere;line-height:1.12;font-weight:600}
</style></head><body><main id="frame"></main><script src="/overlay/regions/app.js"></script></body></html>"""

    val javascript = """'use strict';
(async function () {
 const frame = document.getElementById('frame'), token = location.hash.slice(1);
 const labels = new Map();
 let last = '', stopped = false, revision = null, pollUntil = 0;
 if (token) {
  try {
   const result = await fetch('/overlay/regions/connect', {method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({token})});
   if (!result.ok) return;
   history.replaceState(null, '', location.pathname);
  } catch (_) { return; }
 }
 window.addEventListener('pagehide', () => { stopped = true; });
 function draw(data) {
  if (!data) { frame.replaceChildren(); labels.clear(); return; }
  frame.style.setProperty('--aspect', data.width / data.height);
  const width = frame.clientWidth, height = frame.clientHeight, shown = new Set();
  for (const box of data.labels) {
   const key = [box.x, box.y, box.width, box.height].join(':');
   shown.add(key);
   let label = labels.get(key);
   if (!label) {
    label = document.createElement('div');
    label.className = 'label';
    label.dir = 'auto';
    labels.set(key, label);
    frame.append(label);
   }
   if (label.textContent !== box.text) label.textContent = box.text;
   label.style.left = (100 * box.x / data.width) + '%';
   label.style.top = (100 * box.y / data.height) + '%';
   label.style.width = (100 * box.width / data.width) + '%';
   label.style.height = (100 * box.height / data.height) + '%';
   const fit = Math.min(height * box.height / data.height * .8,
    width * box.width / data.width * 2 / Math.max(1, box.text.length));
   label.style.fontSize = Math.max(6, fit) + 'px';
  }
  for (const [key, label] of labels) {
   if (!shown.has(key)) { label.remove(); labels.delete(key); }
  }
 }
 let current = null;
 function clear() { current = null; last = ''; revision = null; draw(null); }
 window.addEventListener('resize', () => draw(current));
 while (!stopped) {
  try {
   const wait = revision !== null && Date.now() >= pollUntil;
   const path = '/overlay/regions/frame' + (wait ? '?after=' + encodeURIComponent(revision) : '');
   const response = await fetch(path, {cache:'no-store'});
   if (wait && response.status === 429) {
    pollUntil = Date.now() + 5_000;
    continue;
   }
   if (!response.ok) { clear(); break; }
   revision = response.headers.get('X-Hearth-Region-Revision');
   const json = await response.text();
   if (last !== json) { current = JSON.parse(json); draw(current); last = json; }
  } catch (_) { clear(); }
  if (revision === null || Date.now() < pollUntil) await new Promise(resolve => setTimeout(resolve, 250));
 }
})();"""
}
