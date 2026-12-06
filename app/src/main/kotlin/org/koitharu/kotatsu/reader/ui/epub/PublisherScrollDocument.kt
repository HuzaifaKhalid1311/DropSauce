package org.koitharu.kotatsu.reader.ui.epub

/**
 * App-owned code executed by evaluateJavascript in the empty local scroll host.
 * Each XHTML document stays in its own sandboxed iframe: publisher CSS, SVG and
 * relative resource URLs remain isolated, while the outer document alone scrolls.
 */
// Assemble at runtime: the combined JavaScript exceeds the JVM constant-pool string limit.
internal val PUBLISHER_SCROLL_SCRIPT = """
(function(){
 if(window.dsReader)return;
 const doc=document, body=doc.body, frames=new Map();
 const hostStyle=doc.createElement('style');
 hostStyle.textContent='html,body{margin:0;padding:0;overflow-x:hidden;overflow-anchor:none;touch-action:pan-x pan-y pinch-zoom;} iframe{display:block;width:100%;border:0;margin:0;padding:0;overflow:hidden;overflow-anchor:none;touch-action:pan-x pan-y pinch-zoom;}';
 doc.head.appendChild(hostStyle);
 let urls=[], titles=[], css='', bionic=false, bg='#fff', active=-1, target=null, lastHeight=0;
 let updating=false, diagnosticRestore=null, verifyLayout=false, zoomFrozen=false;
 function zoomLocked(){return zoomFrozen||(window.visualViewport?.scale||1)>1.0001;}
 const textPosition=${PUBLISHER_TEXT_POSITION_SCRIPT};
 let decorations={},spoken=null;
 let starting=true, initialBufferPending=false, bufferScheduled=false;
 // The native loading cover hides the first layout without suppressing WebView drawing.
 function updateTail(){
   const last=body.lastElementChild;
   const temporaryTail=(starting||initialBufferPending)&&last&&Number(last.dataset.chapter)<urls.length-1;
   body.style.paddingBottom=last?(temporaryTail?window.innerHeight:Math.max(0,window.innerHeight-last.offsetHeight))+'px':'0px';
 }
 function extendAhead(){
   if(zoomLocked()||starting||initialBufferPending||target||!frames.size||frames.size>=7)return;
   const end=Math.max(...frames.keys()),start=Math.min(...frames.keys());
   // Keep a bounded buffer in both directions to reduce transient scroll
   // range edges on fast flings; still cap the chapter window at seven frames.
   if(end+1<urls.length&&body.scrollHeight-window.scrollY<window.innerHeight*3)create(end+1);
   if(frames.size<7&&start>0&&window.scrollY<window.innerHeight*2)create(start-1);
 }
 function top(f){return f.getBoundingClientRect().top+window.scrollY;}
 function scrollY(y){window.scrollTo(0,Math.max(0,y));}
 function visible(){
   const y=window.scrollY+0.5;
   let found=null;
   for(const f of body.children){
     if(f.tagName!=='IFRAME')continue;
     if(!found || top(f)<=y)found=f;
     if(top(f)>y && found)break;
   }
   return found;
 }
 function position(withAnchor=false){
   const f=visible();
   if(!f)return {chapter:active,fraction:0,ready:false};
   const i=Number(f.dataset.chapter);
   const h=Math.max(1,f.offsetHeight-(i===urls.length-1?window.innerHeight:0));
   const coordinate=Math.max(0,window.scrollY-top(f));
   const p={chapter:i,fraction:Math.max(0,Math.min(1,coordinate/h)),ready:!!f._ready,coordinate,origin:top(f),viewportWidth:window.innerWidth,chapterHeight:f.offsetHeight,range:h};
   if(withAnchor&&p.ready){try{Object.assign(p,textPosition.capture(f.contentDocument,0,coordinate,window.innerWidth,window.innerHeight,false));}catch(e){}}
   return p;
 }
 // A chapter iframe is as tall as its entire content, not one reading screen.
 // Resolve publisher viewport-height units against the outer reading viewport
 // instead, or a 100vh illustration wrapper can grow every time we resize it.
 const viewportUnit=/url\((?:[^()"']|"[^"]*"|'[^']*')*\)|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|(-?(?:\d*\.\d+|\d+\.?\d*))(svh|lvh|dvh|vh|svmin|lvmin|dvmin|vmin|svmax|lvmax|dvmax|vmax)\b/gi;
 function pinViewportUnits(d,readerStyle){
   const root=d.documentElement,w=window.innerWidth,h=window.innerHeight;
   root.style.setProperty('--dropsauce-reader-vh',h/100+'px','important');
   root.style.setProperty('--dropsauce-reader-vmin',Math.min(w,h)/100+'px','important');
   root.style.setProperty('--dropsauce-reader-vmax',Math.max(w,h)/100+'px','important');
   function rewrite(style){
     if(!style)return;
     for(const name of Array.from(style)){
       const value=style.getPropertyValue(name);
       const pinned=value.replace(viewportUnit,(token,n,unit)=>{
         if(n===undefined)return token;
         const kind=unit.toLowerCase().replace(/^[sld](?=v)/,'');
         return 'calc('+n+' * var(--dropsauce-reader-'+kind+'))';
       });
       if(pinned!==value)style.setProperty(name,pinned,style.getPropertyPriority(name));
     }
   }
   const seen=new Set();
   function sheet(s){
     if(!s||seen.has(s)||s.ownerNode===readerStyle)return;
     seen.add(s);
     try{rules(s.cssRules);}catch(e){}
   }
   function rules(list){
     for(const rule of Array.from(list||[])){
       rewrite(rule.style);
       if(rule.styleSheet)sheet(rule.styleSheet);
       if(rule.cssRules)rules(rule.cssRules);
     }
   }
   for(const s of Array.from(d.styleSheets))sheet(s);
   for(const el of d.querySelectorAll('[style]'))rewrite(el.style);
 }
 function apply(f){
   if(!f._ready)return;
   try{
     const d=f.contentDocument,b=d.body;
     if(!b)return;
     d.documentElement.style.setProperty('--dropsauce-native-pixel',(1/window.devicePixelRatio)+'px');
     const structure=titles[Number(f.dataset.chapter)]+':'+bionic,changed=f._structure!==structure;
     if(changed){
       ${PUBLISHER_COMMENT_FOOTER_SCRIPT}(b);
       ${PUBLISHER_READING_ENHANCEMENTS_SCRIPT}(b,titles[Number(f.dataset.chapter)]);
     }
     let st=d.getElementById('__dropsauce_style');
     if(!st){st=d.createElementNS('http://www.w3.org/1999/xhtml','style');st.id='__dropsauce_style';(d.head||d.documentElement).appendChild(st);}
     const cap=Math.max(120,window.innerHeight-32);
     const nextStyle=css+' html,body{height:auto!important;min-height:0!important;max-width:100%!important;overflow:hidden!important;box-sizing:border-box!important;touch-action:pan-x pan-y pinch-zoom!important;} body{display:flow-root;} body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(100vw - 8px))!important;max-height:'+cap+'px!important;height:auto!important;object-fit:contain!important;box-sizing:border-box!important;}';
     if(st.textContent!==nextStyle)st.textContent=nextStyle;
     if(changed||f._viewportSize!==window.innerWidth+':'+window.innerHeight){pinViewportUnits(d,st);f._viewportSize=window.innerWidth+':'+window.innerHeight;}
     if(changed){
     const existing=b.querySelectorAll('b[data-dropsauce-bionic]');
     if(!bionic){existing.forEach(e=>e.replaceWith(d.createTextNode(e.textContent)));if(existing.length)b.normalize();}
     else if(!existing.length){
       const walker=d.createTreeWalker(b,NodeFilter.SHOW_TEXT),nodes=[];
       while(walker.nextNode()){const n=walker.currentNode,p=n.parentElement;if(p&&!p.closest('svg,math,script,style,pre,code,ruby,rt,textarea,button,[data-dropsauce-chapter-heading],[data-dropsauce-scene-break]'))nodes.push(n);}
       for(const n of nodes){
         const re=/[A-Za-z]+/g,t=n.nodeValue,out=d.createDocumentFragment();
         let m,last=0,changed=false;
         while((m=re.exec(t))){
           const w=m[0],bounds=[0,4,12,17,24,29,35,42,48],i=bounds.findIndex(v=>w.length<=v);
           const k=Math.max(0,Math.min(w.length,w.length-(i<0?bounds.length:i)));
           if(!k)continue;
           out.append(d.createTextNode(t.slice(last,m.index)));
           const bold=d.createElementNS('http://www.w3.org/1999/xhtml','b');bold.setAttribute('data-dropsauce-bionic','');bold.textContent=w.slice(0,k);
           out.append(bold,d.createTextNode(w.slice(k)));last=m.index+w.length;changed=true;
         }
         if(changed){out.append(d.createTextNode(t.slice(last)));n.replaceWith(out);}
       }
     }
     f._structure=structure;
     textPosition.invalidate(d);
     paint(f);
     }else textPosition.invalidateGeometry(d);
   }catch(e){}
 }
 function paint(f){
   if(!f?._ready)return;
   const i=Number(f.dataset.chapter);
   textPosition.decorate(f.contentDocument,decorations[i]||[],spoken?.chapter===i?spoken.range:null);
 }
 function setDecorations(bookmarks,current){
   decorations=bookmarks||{};spoken=current;
   frames.forEach(paint);
 }
 function selectedRange(){
   for(const [i,f] of frames){
     if(!f._ready)continue;
     const value=textPosition.selection(f.contentDocument);
     if(value)return {chapter:i,...value};
   }
   return null;
 }
 function pointAt(x,y){
   for(const [i,f] of frames){
     if(!f._ready)continue;
     const r=f.getBoundingClientRect();
     if(x<r.left||x>r.right||y<r.top||y>r.bottom)continue;
     const value=textPosition.point(f.contentDocument,x-r.left,y-r.top);
     if(value)return {chapter:i,...value};
   }
   return null;
 }
 function clearSelection(){
   frames.forEach(f=>{if(f._ready)textPosition.clearSelection(f.contentDocument);});
 }
 let managedChapter=-1,managedId=-1;
 function managedResult(f,value){
   if(!value)return null;
   const rect=f.getBoundingClientRect(),move=p=>({x:p.x+rect.left,top:p.top+rect.top,bottom:p.bottom+rect.top,rtl:p.rtl});
   const moveRect=b=>({left:b.left+rect.left,right:b.right+rect.left,top:b.top+rect.top,bottom:b.bottom+rect.top});
   return {...value,chapter:managedChapter,viewportWidth:window.innerWidth,scrollMin:top(f),scrollMax:Math.max(top(f),top(f)+f.offsetHeight-window.innerHeight),handles:{start:move(value.handles.start),end:move(value.handles.end)},
     bounds:moveRect(value.bounds)};
 }
 function managedClear(id){
   if(id!==managedId)return false;
   const f=frames.get(managedChapter);
   if(f?._ready)textPosition.managedClear(f.contentDocument,id);
   managedChapter=-1;managedId=-1;return true;
 }
 function managedBegin(id,x,y){
   managedClear(managedId);
   for(const [i,f] of frames){
     if(!f._ready)continue;
     const r=f.getBoundingClientRect();
     if(x<r.left||x>r.right||y<r.top||y>r.bottom)continue;
     const value=textPosition.beginManaged(f.contentDocument,id,x-r.left,y-r.top,-1,-r.top,window.innerHeight);
     if(value){managedChapter=i;managedId=id;return managedResult(f,value);}
   }
   return null;
 }
 function managedDrag(id,side,x,y){
   if(id!==managedId)return null;
   const f=frames.get(managedChapter);
   if(!f?._ready)return null;
   const r=f.getBoundingClientRect();
   return managedResult(f,textPosition.dragManaged(f.contentDocument,id,side,x-r.left,y-r.top,-r.top,window.innerHeight));
 }
 function managedState(id,operation='state'){
   if(id!==managedId)return null;
   const f=frames.get(managedChapter);
   if(!f?._ready)return null;
   const d=f.contentDocument;
   const value=operation==='end'?textPosition.endManagedDrag(d,id):operation==='all'?textPosition.allManaged(d,id):textPosition.managedState(d,id);
   return managedResult(f,value);
 }
 function speechTarget(i,n,quote){
   if(zoomLocked())return null;
   if(target||starting)return null;
   const f=frames.get(i);
   if(!f?._ready)return null;
   const coordinate=window.scrollY-top(f);
   const result=textPosition.followAnchor(f.contentDocument,n,quote,0,coordinate,window.innerWidth,window.innerHeight,false);
   return result&&Number.isFinite(result.y)?{y:top(f)+result.y,viewportWidth:window.innerWidth}:null;
 }
 function followSpoken(){
   if(zoomLocked())return;
   if(!spoken||target||starting)return false;
   const f=frames.get(spoken.chapter);
   if(!f?._ready)return false;
   const coordinate=window.scrollY-top(f);
   const result=textPosition.follow(f.contentDocument,spoken.range,0,coordinate,window.innerWidth,window.innerHeight,false);
   if(result&&Number.isFinite(result.y))scrollY(top(f)+result.y);
   return true;
 }
 function measure(f){
   if(zoomLocked()||!f._ready || !f.isConnected)return;
   try{
     const d=f.contentDocument,b=d.body;
     if(!b)return;
     const rect=b.getBoundingClientRect(), styles=f.contentWindow.getComputedStyle(b);
     const viewport=f.contentWindow.innerHeight, margin=parseFloat(styles.marginBottom)||0;
     // In quirks mode body.scrollHeight is at least the current iframe viewport.
     // Counting that viewport as content makes the old height a minimum and
     // adds the body margins again on every resize. Use intrinsic geometry;
     // include genuine overflow, but not the artificial viewport floor.
     let bottom=rect.bottom+margin;
     if(d.compatMode==='BackCompat'){
       // The body rectangle can also be floored at the iframe viewport in
       // BackCompat documents. Measure actual child geometry in that case.
       const range=d.createRange();
       range.selectNodeContents(b);
       const end=range.getBoundingClientRect().bottom;
       const extra=(parseFloat(styles.paddingBottom)||0)+(parseFloat(styles.borderBottomWidth)||0)+margin;
       const last=b.lastElementChild,lastMargin=last?parseFloat(f.contentWindow.getComputedStyle(last).marginBottom)||0:0;
       const intrinsic=Math.max(rect.top+(parseFloat(styles.paddingTop)||0)+(parseFloat(styles.borderTopWidth)||0),
         end+Math.max(0,lastMargin))+extra;
       bottom=rect.height>=viewport-rect.top-margin-1&&rect.bottom<=viewport+1?intrinsic:Math.max(bottom,intrinsic);
       if(b.scrollHeight>viewport+1)bottom=Math.max(bottom,b.scrollHeight);
     }else{
       bottom=Math.max(bottom,rect.top+b.scrollHeight+margin);
     }
     const measured=Math.ceil(bottom);
     f._measurement={mode:d.compatMode,bodyHeight:rect.height,bodyScrollHeight:b.scrollHeight,viewport,measured};
     const h=Math.max(1,Math.min(2000000,measured)), old=f.offsetHeight;
     if(Math.abs(h-old)>1){
       textPosition.invalidateGeometry(f.contentDocument);
       const above=top(f)+old<=window.scrollY+1, before=window.scrollY;
       f.style.height=h+'px';
       updateTail();
       if(above)scrollY(before+h-old);
     }
     if(target&&target.index===Number(f.dataset.chapter)){
       // Measure may run before the compositor accepts the new scroll range.
       // Keep the target until a subsequent snapshot verifies the position.
       attemptSeek();
     }
     extendAhead();
   }catch(e){}
 }
 function create(i){
   if(frames.has(i)||i<0||i>=urls.length)return;
   const f=doc.createElement('iframe');
   f.dataset.chapter=String(i);
   f.setAttribute('sandbox','allow-same-origin');
   f.setAttribute('scrolling','no');
   f.style.height=Math.max(1,window.innerHeight)+'px';
   f.style.background=bg;
   f.title='Chapter '+(i+1);
   f.addEventListener('load',()=>{
     if(!f.isConnected)return;
     try{
       const d=f.contentDocument;
       if(!d||!d.body||d.location.href==='about:blank')return;
       f._ready=true;
       apply(f);
       f._observer?.disconnect();
       if(typeof ResizeObserver==='function'){
         f._observer=new ResizeObserver(()=>measure(f));
         f._observer.observe(d.body);
       }
       d.addEventListener('load',e=>{
         if(e.target?.localName==='link'||e.target?.localName==='style')pinViewportUnits(d,d.getElementById('__dropsauce_style'));
         measure(f);
       },true);
       d.fonts?.ready.then(()=>measure(f));
       // Measure again after the first layout pass even on older WebViews.
       requestAnimationFrame(()=>measure(f));
       // A chapter link stays in the outer reading stream, not in a nested frame.
       d.addEventListener('click',e=>{
         const a=e.target.closest?.('a[href]');
         if(!a)return;
         const href=new URL(a.getAttribute('href'),d.location.href);
         const index=urls.indexOf(href.origin+href.pathname);
         if(index<0||zoomLocked()){e.preventDefault();return;}
         e.preventDefault();
         let fragment='';
         try{fragment=decodeURIComponent(href.hash.slice(1));}catch(e){return;}
         seek(index,0,fragment?{fragment}:null);
       },true);
       measure(f);
     }catch(e){}
   });
   frames.set(i,f);
   const next=Array.from(body.children).find(x=>Number(x.dataset.chapter)>i);
   const before=window.scrollY, anchor=visible();
   f.src=urls[i];
   body.insertBefore(f,next||null);
   updateTail();
   if(anchor&&i<Number(anchor.dataset.chapter))scrollY(before+f.offsetHeight);
 }
 function remove(i){
   const f=frames.get(i);if(!f)return;
   const above=top(f)+f.offsetHeight<=window.scrollY+1, before=window.scrollY,h=f.offsetHeight;
   f._observer?.disconnect();f.remove();frames.delete(i);
   updateTail();
   if(above)scrollY(before-h);
 }
 function windowFor(i){
   if(zoomLocked()||updating)return;
   updating=true;
   const lo=Math.max(0,i-1),hi=Math.min(urls.length-1,i+2);
   for(let n=lo;n<=hi;n++)create(n);
   for(const n of Array.from(frames.keys())){
     const f=frames.get(n),r=f.getBoundingClientRect();
     if(n!==managedChapter&&(n<lo||n>hi)&&(r.bottom<=0||r.top>=window.innerHeight))remove(n);
   }
   updating=false;
 }
 function desiredCoordinate(f,t){
   const i=t.index,h=Math.max(1,f.offsetHeight-(i===urls.length-1?window.innerHeight:0));
   let coordinate=Math.max(0,h*t.fraction),matched=false;
   const saved=t.position;
   if(saved){
     if(saved.fragment){
       const el=f.contentDocument.getElementById(saved.fragment);
       if(el){
         const rect=el.getBoundingClientRect();
         coordinate=rect.top-(window.innerHeight-Math.min(rect.height,window.innerHeight))/2;
         // A target near the start of a mounted chapter may share the viewport with its predecessor.
         return Math.max(-top(f),Math.min(h,coordinate));
       }
     }else if(saved.exact&&Number.isFinite(saved.coordinate)){coordinate=saved.coordinate;matched=true;}
     else if(saved.anchor>=0){
       try{
         const point=textPosition.locate(f.contentDocument,saved.anchor,saved.quote||'');
         if(point&&Number.isFinite(point.y)){
           const y=point.y-(saved.inset||0);
           if(y>1||t.fraction<.02||h<window.innerHeight){coordinate=y;matched=true;}
         }
       }catch(e){}
     }
   }
   // A not-yet-laid-out range must not collapse a nonzero fallback to the start.
   if(!Number.isFinite(coordinate)||(coordinate<=0&&!matched&&t.fraction>0))coordinate=h*t.fraction;
   return Math.max(0,Math.min(i===urls.length-1?h:Math.max(0,h-2),coordinate));
 }
 function attemptSeek(verify=false){
   const t=target;
   if(!t)return false;
   const f=frames.get(t.index);
   if(!f?._ready)return false;
   // Flush layout after the iframe height changes; a later snapshot checks
   // the actual scroll, rather than assuming the immediate command succeeded.
   const coordinate=desiredCoordinate(f,t),wanted=top(f)+coordinate;
   t.coordinate=coordinate;
   t.wanted=wanted;
   t.height=f.offsetHeight;
   const root=doc.scrollingElement||doc.documentElement;
   const max=Math.max(0,root.scrollHeight-window.innerHeight);
   if(wanted>max+2){t.verified=0;return false;}
   if(Math.abs(window.scrollY-wanted)>2){
     t.verified=0;
     root.scrollTop=wanted;
     scrollY(wanted);
     return false;
   }
   // Only a verified snapshot may release the initial loading cover.
   if(!verify)return false;
   // Mixed/remote documents may still reflow after their iframe load event.
   // Do not release the pending history position until the measured target
   // survives consecutive snapshots with settled eager resources.
   if(verifyLayout){
     const d=f.contentDocument;
     const unsettled=d.fonts?.status==='loading'||Array.from(d.images||[]).some(img=>img.loading!=='lazy'&&!img.complete);
     if(unsettled){t.verified=0;return false;}
     const same=t.verifiedHeight===f.offsetHeight&&Math.abs((t.verifiedCoordinate??-999)-coordinate)<=2;
     t.verified=same?(t.verified||0)+1:1;
     t.verifiedHeight=f.offsetHeight;t.verifiedCoordinate=coordinate;
     if(t.verified<2)return false;
   }
   if(starting){
     // The saved chapter can be correctly positioned over temporary blank tail
     // padding. Load just enough following content to paint this first screen.
     let remaining=coordinate+window.innerHeight-f.offsetHeight;
     for(let i=t.index+1;remaining>1&&i<urls.length&&i<=t.index+6;i++){
       create(i);
       const next=frames.get(i);
       if(!next?._ready||!next._measurement){
         // A slow neighbouring document must not block reading the saved one.
         t.neighbourSince??=performance.now();
         if(performance.now()-t.neighbourSince<1000)return false;
         break;
       }
       remaining-=next.offsetHeight;
     }
   }
   diagnosticRestore={chapter:t.index,requestedFraction:t.fraction,requestedAnchor:t.position?.anchor??-1,wanted:coordinate,actual:window.scrollY-top(f),height:f.offsetHeight};
   target=null;
   if(starting){starting=false;initialBufferPending=true;}
   else if(!initialBufferPending)windowFor(t.index);
   return true;
 }
 // Interactive slider navigation must not arm the restoration target.
 // Return live iframe geometry for one native scrollTo, leaving Chromium's
 // current inertial scrolling alone rather than repeatedly pinning a target.
 function sliderTarget(i,fraction){
   if(target||starting)return null;
   const f=frames.get(i);
   if(!f?._ready)return null;
   const coordinate=desiredCoordinate(f,{index:i,fraction,position:null});
   const root=doc.scrollingElement||doc.documentElement;
   return {y:Math.min(top(f)+coordinate,Math.max(0,root.scrollHeight-window.innerHeight)),viewportWidth:window.innerWidth};
 }
 function seek(i,fraction,saved=null){
   if(zoomLocked())return;
   if(i<0||i>=urls.length)return;
   managedClear(managedId);
   if(!frames.has(i)){
     for(const n of Array.from(frames.keys()))remove(n);
     if(starting)create(i);else windowFor(i);
   }
   active=i;
   if(!frames.has(i))return;
   diagnosticRestore=null;
   target={index:i,fraction:fraction,position:saved};
   attemptSeek();
 }
 function style(s,background,bold){
   if(css===s&&bg===background&&bionic===bold)return;
   const restoring=!!target||starting;
   const p=position(!restoring);
   css=s;bg=background;bionic=bold;
   body.style.background=bg;doc.documentElement.style.background=bg;
   frames.forEach(f=>{f.style.background=bg;apply(f);});
   frames.forEach(measure);
   if(!restoring&&p.ready&&!target&&!starting)seek(p.chapter,p.fraction,{anchor:p.anchor,inset:p.inset,quote:p.quote});
   else if(target&&!starting)attemptSeek();
 }
 function snapshot(withAnchor=false){
   if(zoomLocked())return {chapter:active,ready:false,zoomFrozen:true};
   if(target)attemptSeek(true);
   if(target||starting)return {chapter:target?target.index:active,fraction:target?target.fraction:0,ready:false,
     wanted:target?.wanted,coordinate:target?.coordinate,viewportWidth:window.innerWidth,chapterHeight:target?.height};
   const p=position();
   if(initialBufferPending&&p.ready&&p.chapter===active){
     if(!bufferScheduled){
       bufferScheduled=true;
       // Keep the temporary scroll tail until the next frame has been inserted.
       // Removing it sooner clamps the saved position near the end of a chapter.
       setTimeout(()=>{
         if(!initialBufferPending)return;
         if(zoomLocked()){bufferScheduled=false;return;}
         if(active>=0)windowFor(active);
         initialBufferPending=false;
         updateTail();
       },120);
     }
     return position(withAnchor);
   }
   if(p.chapter>=0&&p.chapter!==active){active=p.chapter;windowFor(active);}
   // A run of very short chapters may fit within one viewport. Extend the
   // forward buffer as needed, but do not grow it without a limit.
   if(active>=0)extendAhead();
   // Window eviction can move the iframe origin; sample after all adjustments.
   return position(withAnchor);
 }
 window.addEventListener('resize',()=>{
   if(zoomLocked())return;
   const size=window.innerWidth+':'+window.innerHeight;
   if(lastHeight===size)return;
   lastHeight=size;
   frames.forEach(f=>{apply(f);measure(f);});
   updateTail();
 });
 window.dsReader={
   init(list,chapterTitles,i,fraction,s,background,bold,saved=null,stableLayout=false){urls=list;titles=chapterTitles;css=s;bg=background;bionic=bold;verifyLayout=stableLayout;body.style.background=bg;doc.documentElement.style.background=bg;seek(i,fraction,saved);},
   freezeZoom(frozen){
     zoomFrozen=!!frozen;
     if(!zoomFrozen){
       const size=window.innerWidth+':'+window.innerHeight;
       if(lastHeight!==size){lastHeight=size;frames.forEach(apply);}
       frames.forEach(measure);updateTail();
     }
   },
   style,seek,sliderTarget,setDecorations,selectedRange,pointAt,clearSelection,managedBegin,managedDrag,managedState,managedClear,followSpoken,speechTarget,snapshot(withAnchor=false,diagnostics=false){
     const p=snapshot(withAnchor);
     if(diagnostics){
       try{
         const f=frames.get(p.chapter), next=frames.get(p.chapter+1);
         const images=f?Array.from(f.contentDocument?.images||[]):[];
         p.debug={frames:frames.size,hostY:window.scrollY,hostMax:Math.max(0,(doc.scrollingElement||doc.documentElement).scrollHeight-window.innerHeight),viewportHeight:window.innerHeight,
           currentReady:!!f?._ready,nextPresent:!!next,nextReady:!!next?._ready,nextHeight:next?.offsetHeight??-1,
           images:images.length,pendingImages:images.filter(img=>!img.complete).length,failedImages:images.filter(img=>img.complete&&img.naturalWidth===0).length,
           restoring:!!target,restore:diagnosticRestore,measurement:f?._measurement};
       }catch(e){}
     }
     return p;
   }
 };
})();
"""
