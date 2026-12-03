package org.koitharu.kotatsu.reader.ui.epub

/**
 * App-owned code executed by evaluateJavascript in the empty local scroll host.
 * Each XHTML document stays in its own sandboxed iframe: publisher CSS, SVG and
 * relative resource URLs remain isolated, while the outer document alone scrolls.
 */
internal const val PUBLISHER_SCROLL_SCRIPT = """
(function(){
 if(window.dsReader)return;
 const doc=document, body=doc.body, frames=new Map();
 const hostStyle=doc.createElement('style');
 hostStyle.textContent='html,body{margin:0;padding:0;overflow-x:hidden;overflow-anchor:none;} iframe{display:block;width:100%;border:0;margin:0;padding:0;overflow:hidden;overflow-anchor:none;}';
 doc.head.appendChild(hostStyle);
 let urls=[], titles=[], css='', bionic=false, bg='#fff', active=-1, target=null, lastHeight=0;
 let updating=false, lastRestore=null;
 const textPosition=${PUBLISHER_TEXT_POSITION_SCRIPT};
 let starting=true, initialBufferPending=false, bufferScheduled=false;
 // The native loading cover hides the first layout without suppressing WebView drawing.
 function updateTail(){
   const last=body.lastElementChild;
   const temporaryTail=(starting||initialBufferPending)&&last&&Number(last.dataset.chapter)<urls.length-1;
   body.style.paddingBottom=last?(temporaryTail?window.innerHeight:Math.max(0,window.innerHeight-last.offsetHeight))+'px':'0px';
 }
 function extendAhead(){
   if(starting||initialBufferPending||target||!frames.size||frames.size>=7)return;
   const end=Math.max(...frames.keys());
   if(end+1<urls.length&&body.scrollHeight-window.scrollY<window.innerHeight*1.5)create(end+1);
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
 function apply(f){
   if(!f._ready)return;
   try{
     const d=f.contentDocument,b=d.body;
     if(!b)return;
     ${PUBLISHER_COMMENT_FOOTER_SCRIPT}(b);
     ${PUBLISHER_READING_ENHANCEMENTS_SCRIPT}(b,titles[Number(f.dataset.chapter)]);
     let st=d.getElementById('__dropsauce_style');
     if(!st){st=d.createElementNS('http://www.w3.org/1999/xhtml','style');st.id='__dropsauce_style';(d.head||d.documentElement).appendChild(st);}
     const cap=Math.max(120,window.innerHeight-32);
     st.textContent=css+' html,body{height:auto!important;min-height:0!important;max-width:100%!important;overflow:hidden!important;box-sizing:border-box!important;} body{display:flow-root;} body :is(img,svg,video,canvas){max-width:100%!important;max-width:min(100%,calc(100vw - 8px))!important;max-height:'+cap+'px!important;height:auto!important;object-fit:contain!important;box-sizing:border-box!important;}';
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
     textPosition.invalidate(d);
   }catch(e){}
 }
 function measure(f){
   if(!f._ready || !f.isConnected)return;
   try{
     const b=f.contentDocument.body;
     if(!b)return;
     const rect=b.getBoundingClientRect(), styles=f.contentWindow.getComputedStyle(b);
     const measured=Math.ceil(Math.max(rect.bottom,rect.top+b.scrollHeight)+(parseFloat(styles.marginBottom)||0));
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
       d.addEventListener('load',()=>measure(f),true);
       d.fonts?.ready.then(()=>measure(f));
       // Measure again after the first layout pass even on older WebViews.
       requestAnimationFrame(()=>measure(f));
       // A chapter link stays in the outer reading stream, not in a nested frame.
       d.addEventListener('click',e=>{
         const a=e.target.closest?.('a[href]');
         if(!a)return;
         const href=new URL(a.getAttribute('href'),d.location.href);
         const index=urls.indexOf(href.origin+href.pathname);
         if(index<0){e.preventDefault();return;}
         e.preventDefault();
         seek(index,0);
         if(href.hash){
           const frame=frames.get(index);
           const go=()=>{
             try{const el=frame.contentDocument.getElementById(decodeURIComponent(href.hash.slice(1)));
             if(el)scrollY(top(frame)+el.getBoundingClientRect().top);}catch(e){}
           };
           if(frame?._ready)go();else frame?.addEventListener('load',go,{once:true});
         }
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
   if(updating)return;
   updating=true;
   const lo=Math.max(0,i-1),hi=Math.min(urls.length-1,i+2);
   for(let n=lo;n<=hi;n++)create(n);
   for(const n of Array.from(frames.keys())){
     const f=frames.get(n),r=f.getBoundingClientRect();
     if((n<lo||n>hi)&&(r.bottom<=0||r.top>=window.innerHeight))remove(n);
   }
   updating=false;
 }
 function desiredCoordinate(f,t){
   const i=t.index,h=Math.max(1,f.offsetHeight-(i===urls.length-1?window.innerHeight:0));
   let coordinate=Math.max(0,h*t.fraction),matched=false;
   const saved=t.position;
   if(saved){
     if(saved.exact&&Number.isFinite(saved.coordinate)){coordinate=saved.coordinate;matched=true;}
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
   if(wanted>max+2)return false;
   if(Math.abs(window.scrollY-wanted)>2){
     root.scrollTop=wanted;
     scrollY(wanted);
     return false;
   }
   // Only a verified snapshot may release the initial loading cover.
   if(!verify)return false;
   lastRestore={requestedFraction:t.fraction,requestedAnchor:t.position?.anchor,wanted:coordinate,actual:window.scrollY-top(f),height:f.offsetHeight};
   target=null;
   if(starting){starting=false;initialBufferPending=true;}
   else if(!initialBufferPending)windowFor(t.index);
   return true;
 }
 function seek(i,fraction,saved=null){
   if(i<0||i>=urls.length)return;
   if(!frames.has(i)){
     for(const n of Array.from(frames.keys()))remove(n);
     if(starting)create(i);else windowFor(i);
   }
   active=i;
   if(!frames.has(i))return;
   target={index:i,fraction:fraction,position:saved};
   attemptSeek();
 }
 function style(s,background,bold){
   if(css===s&&bg===background&&bionic===bold)return;
   const restoring=!!target||starting;
   const p=position(!restoring);
   css=s;bg=background;bionic=bold;
   body.style.background=bg;doc.documentElement.style.background=bg;
   frames.forEach(f=>{f.style.background=bg;apply(f);measure(f);});
   if(!restoring&&p.ready&&!target&&!starting)seek(p.chapter,p.fraction,{anchor:p.anchor,inset:p.inset,quote:p.quote});
 }
 function snapshot(withAnchor=false){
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
         if(active>=0)windowFor(active);
         initialBufferPending=false;
         updateTail();
       },120);
     }
     return Object.assign(position(withAnchor),{restore:lastRestore});
   }
   if(p.chapter>=0&&p.chapter!==active){active=p.chapter;windowFor(active);}
   // A run of very short chapters may fit within one viewport. Extend the
   // forward buffer as needed, but do not grow it without a limit.
   if(active>=0)extendAhead();
   // Window eviction can move the iframe origin; sample after all adjustments.
   return position(withAnchor);
 }
 window.addEventListener('resize',()=>{
   if(lastHeight===window.innerHeight)return;
   lastHeight=window.innerHeight;
   frames.forEach(f=>{apply(f);measure(f);});
   updateTail();
 });
 window.dsReader={
   init(list,chapterTitles,i,fraction,s,background,bold,saved=null){urls=list;titles=chapterTitles;css=s;bg=background;bionic=bold;body.style.background=bg;doc.documentElement.style.background=bg;seek(i,fraction,saved);},
   style,seek,snapshot
 };
})();
"""
