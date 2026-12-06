package org.koitharu.kotatsu.reader.ui.epub

import org.json.JSONObject

/** In-memory layout information only. Persistent history uses native ReaderState. */
internal data class PublisherReadingPosition(
	val paged: Boolean,
	val layout: String,
	val coordinate: Double,
	val anchor: Int = -1,
	val inset: Double = 0.0,
	val fraction: Double = 0.0,
	val quote: String = "",
) {
	fun json(): JSONObject = JSONObject()
		.put("paged", paged).put("layout", layout).put("coordinate", coordinate)
		.put("anchor", anchor).put("inset", inset).put("fraction", fraction).put("quote", quote)

	fun textAnchor() = PublisherTextAnchor(anchor, quote)
}

/**
 * One normalized text index per live chapter document. A WeakMap lets evicted
 * iframes be collected. Rebuild only after DOM-changing style work. The page
 * table is generated once during pagination, not on individual page turns.
 */
internal val PUBLISHER_TEXT_POSITION_SCRIPT = """
(function(){
 const cache=new WeakMap();
 const ignored=/[\s\u200b\u2060\ufeff\u00ad\ufffc]/;
 const painted=new WeakMap();
 function invalidate(d){cache.delete(d);painted.delete(d);}
 function index(d){
   const old=cache.get(d);if(old)return old;
   const list=[],byNode=new Map(),parts=[];
   let length=0;
   if(d.body){
     const walker=d.createTreeWalker(d.body,NodeFilter.SHOW_TEXT);
     while(walker.nextNode()){
       const node=walker.currentNode,p=node.parentElement;
       if(!p||p.closest('script,style,noscript,svg,math,[data-dropsauce-chapter-heading]'))continue;
       const raw=node.nodeValue,offsets=[],chars=[];
       for(let k=0;k<raw.length;k++)if(!ignored.test(raw[k])){offsets.push(k);chars.push(raw[k]);}
       if(!offsets.length)continue;
       const item={node,start:length,offsets};
       list.push(item);byNode.set(node,item);
       parts.push(chars.join(''));length+=offsets.length;
     }
   }
   const result={list,byNode,text:parts.join('')};
   cache.set(d,result);return result;
 }
 function lowerBound(a,v){
   let lo=0,hi=a.length;
   while(lo<hi){const m=(lo+hi)>>>1;if(a[m]<v)lo=m+1;else hi=m;}
   return lo;
 }
 function anchor(idx,n,inset=0){
   return {anchor:n,inset,quote:n>=0?idx.text.slice(n,n+40):''};
 }
 function match(idx,n,quote){
   if(!idx.text.length||!Number.isInteger(n)||n<0)return -1;
   n=Math.min(n,idx.text.length-1);
   if(!quote||idx.text.startsWith(quote,n))return n;
   for(const size of new Set([quote.length,Math.min(24,quote.length),Math.min(12,quote.length)])){
     if(size<6&&size!==quote.length)continue;
     const needle=quote.slice(0,size),before=idx.text.lastIndexOf(needle,n),after=idx.text.indexOf(needle,n);
     const hit=before<0?after:after<0?before:n-before<=after-n?before:after;
     if(hit>=0)return hit;
   }
   return -1;
 }
 function rectAt(r,item,i){
   const k=item.offsets[i];
   r.setStart(item.node,k);r.setEnd(item.node,k+1);
   return r.getBoundingClientRect();
 }
 function locate(d,n,quote=''){
   const idx=index(d),k=match(idx,n,quote);
   if(k<0)return null;
   let lo=0,hi=idx.list.length;
   while(lo<hi){const m=(lo+hi)>>>1;if(idx.list[m].start+idx.list[m].offsets.length<=k)lo=m+1;else hi=m;}
   const item=idx.list[lo];if(!item)return null;
   const b=rectAt(d.createRange(),item,k-item.start);
   return b.height?{x:b.left,y:b.top}:null;
 }
 function invalidateGeometry(d){const idx=cache.get(d);if(idx)idx.vertical=null;}
 // Hit testing in an iframe can be clipped by the outer viewport. Use text
 // range geometry instead, in the iframe's own document coordinate system.
 function captureVertical(d,y,h){
   const idx=index(d),range=d.createRange(),scroll=d.defaultView.scrollY||0;
   const wanted=y+scroll;
   if(!idx.vertical){
     idx.vertical=[];
     for(const item of idx.list){
       range.selectNodeContents(item.node);
       const b=range.getBoundingClientRect();
       if(b.width>0&&b.height>0)idx.vertical.push({item,bottom:b.bottom+scroll});
     }
     idx.vertical.sort((a,b)=>a.bottom-b.bottom);
   }
   const rows=idx.vertical;
   let lo=0,hi=rows.length;
   while(lo<hi){const m=(lo+hi)>>>1;if(rows[m].bottom<=wanted)lo=m+1;else hi=m;}
   for(let j=lo;j<rows.length;j++){
     const item=rows[j].item;
     let a=0,b=item.offsets.length;
     while(a<b){const m=(a+b)>>>1;if(rectAt(range,item,m).bottom+scroll<=wanted)a=m+1;else b=m;}
     if(a>=item.offsets.length)continue;
     const rect=rectAt(range,item,a);
     if(!rect.height||rect.bottom<=y)continue;
     // A caption below artwork can be visible from many different scroll positions.
     // History stores a text offset without its inset. Let it use the chapter
     // fraction when the next line is more than one line below the viewport top.
     if(rect.top>=y+h||rect.top-y>rect.height)break;
     return anchor(idx,item.start+a,rect.top-y);
   }
   return {anchor:-1,inset:0,quote:''};
 }
 function capture(d,x,y,w,h,paged){
   if(!d.body)return {anchor:-1,inset:0,quote:''};
   if(!paged)return captureVertical(d,y,h);
   if(!d.caretRangeFromPoint)return {anchor:-1,inset:0,quote:''};
   const idx=index(d),limit=Math.min(h,180),range=d.createRange();
   for(let dy=2;dy<limit;dy+=6){
     for(const dx of [Math.min(24,w/3),w*.12,w*.25,w*.5,w*.8]){
       const r=d.caretRangeFromPoint(x+dx,y+dy),item=r&&idx.byNode.get(r.startContainer);
       if(!item)continue;
       const k=Math.min(lowerBound(item.offsets,r.startOffset),item.offsets.length-1);
       const b=rectAt(range,item,k);
       if(!b.height||b.bottom<y-2||b.top>y+limit||b.right<x||b.left>x+w)continue;
       // Pin the start of the visible line, not a random word near the probe.
       let first=k;
       while(first>0){
         const prev=rectAt(range,item,first-1);
         if(Math.abs(prev.top-b.top)>2||prev.right<x)break;
         first--;
       }
       return anchor(idx,item.start+first,b.top-y);
     }
   }
   return {anchor:-1,inset:0,quote:''};
 }
 function pages(d,width,count){
   const idx=index(d),out=Array.from({length:count},()=>null);
   if(!width||!count)return out;
   const scroll=d.defaultView.scrollX,range=d.createRange();
   let remaining=count;
   const column=b=>Math.max(0,Math.min(count-1,Math.floor((b.left+scroll+1)/width)));
   for(const item of idx.list){
     range.selectNodeContents(item.node);
     const columns=new Set();
     for(const b of range.getClientRects())if(b.width>0&&b.height>0&&out[column(b)]===null)columns.add(column(b));
     for(const p of columns){
       // The text node can wrap across several columns; binary-search the
       // first meaningful character of the requested column.
       let lo=0,hi=item.offsets.length;
       while(lo<hi){const m=(lo+hi)>>>1;if(column(rectAt(range,item,m))<p)lo=m+1;else hi=m;}
       if(lo<item.offsets.length){
         const b=rectAt(range,item,lo);
         if(b.height&&column(b)===p){
           out[p]=anchor(idx,item.start+lo);
           if(--remaining===0)return out;
         }
       }
     }
   }
   return out;
 }
 // Resolve meaningful character offsets through the same index used by history.
 function character(idx,k){
   if(k<0||k>=idx.text.length)return null;
   let lo=0,hi=idx.list.length;
   while(lo<hi){const m=(lo+hi)>>>1;if(idx.list[m].start+idx.list[m].offsets.length<=k)lo=m+1;else hi=m;}
   const item=idx.list[lo];
   return item?{node:item.node,offset:item.offsets[k-item.start]}:null;
 }
 function textRange(d,start,end,expected){
   const idx=index(d),a=match(idx,start.anchor,start.quote||''),b=match(idx,end.anchor,end.quote||'');
   if(a<0||b<a)return null;
   if(typeof expected==='string'&&idx.text.slice(a,b+1)!==Array.from(expected).filter(c=>!ignored.test(c)).join(''))return null;
   const first=character(idx,a),last=character(idx,b);
   if(!first||!last)return null;
   const r=d.createRange();
   r.setStart(first.node,first.offset);r.setEnd(last.node,last.offset+1);
   return r;
 }
 function selection(d){
   clampPageSelection(d);
   const sel=d.defaultView.getSelection();
   if(!sel||sel.isCollapsed||!sel.rangeCount)return null;
   return rangeValue(d,sel.getRangeAt(0),sel.toString().trim());
 }
 function rangeValue(d,r,selectedText=null){
   const idx=index(d);
   if(!idx.text.length||!r||r.collapsed)return null;
   const text=selectedText??r.toString().trim();
   if(!text||text.length>32768)return null;
   // Binary-search the indexed text instead of walking the selected DOM subtree.
   let lo=0,hi=idx.text.length;
   while(lo<hi){const m=(lo+hi)>>>1,c=character(idx,m);if(r.comparePoint(c.node,c.offset)<0)lo=m+1;else hi=m;}
   const a=lo;
   lo=a;hi=idx.text.length;
   while(lo<hi){const m=(lo+hi)>>>1,c=character(idx,m);if(r.comparePoint(c.node,c.offset+1)>0)hi=m;else lo=m+1;}
   const b=lo-1;
   if(a>b||b>=idx.text.length)return null;
   return {start:anchor(idx,a),end:anchor(idx,b),text};
 }
 function point(d,x,y){
   const r=d.caretRangeFromPoint?.(x,y);
   if(!r)return null;
   const idx=index(d),item=idx.byNode.get(r.startContainer);
   if(!item)return null;
   const k=Math.min(item.offsets.length-1,lowerBound(item.offsets,r.startOffset));
   const rect=rectAt(d.createRange(),item,k);
   if(rect.height<=0||y<rect.top-4||y>rect.bottom+4||x<rect.left-16||x>rect.right+16)return null;
   return anchor(idx,item.start+k);
 }
 // A paginated document contains many CSS columns in one DOM. Chromium's
 // default drag can select through the next column. Clamp the DOM range to
 // the actual text bounds of the page on which selection started.
 const pageLocks=new WeakMap();
 function pageBounds(d,page,width){
   const idx=index(d),range=d.createRange(),scroll=d.defaultView.scrollX;
   const left=page*width,right=left+width;
   const inPage=b=>b.width>0&&b.height>0&&b.right+scroll>left+0.5&&b.left+scroll<right-0.5;
   const column=(item,i)=>Math.floor((rectAt(range,item,i).left+scroll+1)/width);
   let first=null,last=null;
   for(const item of idx.list){
     range.selectNodeContents(item.node);
     if(!Array.from(range.getClientRects()).some(inPage))continue;
     let lo=0,hi=item.offsets.length;
     while(lo<hi){const m=(lo+hi)>>>1;if(column(item,m)<page)lo=m+1;else hi=m;}
     const a=lo;
     hi=item.offsets.length;
     while(lo<hi){const m=(lo+hi)>>>1;if(column(item,m)<=page)lo=m+1;else hi=m;}
     const b=lo-1;
     if(a>b||!inPage(rectAt(range,item,a))||!inPage(rectAt(range,item,b)))continue;
     if(!first)first={node:item.node,offset:item.offsets[a]};
     last={node:item.node,offset:item.offsets[b]+1};
   }
   if(!first||!last)return null;
   const bounds=d.createRange();
   bounds.setStart(first.node,first.offset);bounds.setEnd(last.node,last.offset);
   return bounds;
 }
 // Selection handles may be Android popup windows, so pointer coordinates
 // are not always delivered to the DOM. Use geometry when they are available;
 // otherwise reject a sudden leap to a page edge from a distant previous line.
 function caretRect(d,node,offset){
   if(!node||node.nodeType!==3||!node.length)return null;
   const r=d.createRange(),k=Math.max(0,Math.min(node.length-1,offset));
   r.setStart(node,k);r.setEnd(node,k+1);
   const b=r.getBoundingClientRect();
   return b.height>0?b:null;
 }
 // Index only the visible page's glyphs, once per selection. A margin is
 // mapped to the closest line and then the closest insertion point on that
 // line; caretRangeFromPoint in blank space can resolve to another paragraph.
 function selectionLines(d,lock){
   if(lock.lines)return lock.lines;
   const idx=index(d),limits=lock.bounds,range=d.createRange();
   let lo=0,hi=idx.text.length;
   while(lo<hi){const m=(lo+hi)>>>1,c=character(idx,m);if(limits.comparePoint(c.node,c.offset)<0)lo=m+1;else hi=m;}
   const first=lo;
   hi=idx.text.length;
   while(lo<hi){const m=(lo+hi)>>>1,c=character(idx,m);if(limits.comparePoint(c.node,c.offset+1)>0)hi=m;else lo=m+1;}
   const lines=[],directions=new Map();
   // Bound work for unusually dense or malformed pages.
   for(let k=first;k<lo&&k-first<12000;k++){
     const c=character(idx,k);
     if(!c)continue;
     const value=c.node.nodeValue;
     // Do not place a caret between UTF-16 surrogate halves.
     if(c.offset>0&&/[\uDC00-\uDFFF]/.test(value[c.offset])&&/[\uD800-\uDBFF]/.test(value[c.offset-1]))continue;
     const length=/[\uD800-\uDBFF]/.test(value[c.offset])&&/[\uDC00-\uDFFF]/.test(value[c.offset+1]||'')?2:1;
     range.setStart(c.node,c.offset);range.setEnd(c.node,Math.min(c.node.length,c.offset+length));
     const rect=range.getBoundingClientRect();
     if(rect.width<=0||rect.height<=0)continue;
     const y=(rect.top+rect.bottom)/2;
     let row=lines.find(r=>Math.abs(r.y-y)<=Math.max(2,Math.min(r.height,rect.height)*.4));
     if(!row){row={y,height:rect.height,carets:[]};lines.push(row);}
     let rtl=directions.get(c.node);
     if(rtl===undefined){rtl=d.defaultView.getComputedStyle(c.node.parentElement).direction==='rtl';directions.set(c.node,rtl);}
     row.carets.push({x:rtl?rect.right:rect.left,node:c.node,offset:c.offset});
     row.carets.push({x:rtl?rect.left:rect.right,node:c.node,offset:c.offset+length});
   }
   lock.lines=lines;
   return lines;
 }
 function nearestCaret(d,x,y,lock){
   const lines=selectionLines(d,lock);
   let row=null,best=Infinity;
   for(const candidate of lines){
     const distance=Math.max(0,Math.abs(candidate.y-y)-candidate.height/2);
     if(distance<best){row=candidate;best=distance;}
   }
   if(!row)return null;
   let result=null,score=Infinity;
   for(const caret of row.carets){
     const distance=Math.abs(caret.x-x);
     if(distance<score&&lock.bounds.comparePoint(caret.node,caret.offset)===0){
       score=distance;result=[caret.node,caret.offset];
     }
   }
   return result;
 }
 // A native endpoint can be an element boundary, a whitespace offset, or
 // a text-node offset. Compare positions in the meaningful text index, not
 // node identity. Chromium can rewrite both endpoints even when one handle moves.
 function boundaryIndex(d,point){
   const idx=index(d),item=idx.byNode.get(point[0]);
   if(item)return item.start+lowerBound(item.offsets,point[1]);
   const r=d.createRange();
   try{r.setStart(...point);r.collapse(true);}catch(e){return -1;}
   let lo=0,hi=idx.text.length;
   while(lo<hi){
     const m=(lo+hi)>>>1,c=character(idx,m);
     if(r.comparePoint(c.node,c.offset)<0)lo=m+1;else hi=m;
   }
   return lo;
 }
 function boundaryRect(d,key,end){
   const idx=index(d),k=Math.max(0,Math.min(idx.text.length-1,key-(end?1:0)));
   const c=character(idx,k);
   return c?caretRect(d,c.node,c.offset):null;
 }
 function rememberSelection(d,lock,sel){
   const r=sel.getRangeAt(0),a=[r.startContainer,r.startOffset],b=[r.endContainer,r.endOffset];
   lock.previous={a,b,ak:boundaryIndex(d,a),bk:boundaryIndex(d,b)};
 }
 function samePoint(a,b){return a&&b&&a[0]===b[0]&&a[1]===b[1];}
 function distanceTo(rect,p){
   if(!rect)return Infinity;
   const dx=Math.max(rect.left-p.x,p.x-rect.right,0);
   const dy=Math.max(rect.top-p.y,p.y-rect.bottom,0);
   return Math.hypot(dx,dy);
 }
 function clampPageSelection(d){
   const lock=pageLocks.get(d),sel=d.defaultView.getSelection();
   if(!lock||lock.updating||!sel||sel.isCollapsed||!sel.rangeCount)return;
   const limits=lock.bounds,r=sel.getRangeAt(0);
   const start=limits.comparePoint(r.startContainer,r.startOffset);
   const end=limits.comparePoint(r.endContainer,r.endOffset);
   const backwards=sel.anchorNode===r.endContainer&&sel.anchorOffset===r.endOffset;
   let a=start<0?[limits.startContainer,limits.startOffset]:[r.startContainer,r.startOffset];
   let b=end>0?[limits.endContainer,limits.endOffset]:[r.endContainer,r.endOffset];
   const prev=lock.previous;
   let corrected=start!==0||end!==0;
   if(start>0||end<0){
     if(!prev){sel.removeAllRanges();return;}
     a=prev.a;b=prev.b;corrected=true;
   }else if(prev){
     const ak=boundaryIndex(d,a),bk=boundaryIndex(d,b);
     const da=Math.abs(ak-prev.ak),db=Math.abs(bk-prev.bk);
     const pointer=lock.pointer, fresh=pointer&&performance.now()-pointer.time<220;
     if((da===0&&!samePoint(a,prev.a))||(db===0&&!samePoint(b,prev.b)))lock.equivalent++;
     if(da||db){
       lock.moves++;
       if(da&&db)lock.bothMoved++;
       const ar=boundaryRect(d,prev.ak,false),br=boundaryRect(d,prev.bk,true);
       // Prefer the endpoint that actually remained fixed, allowing one
       // character of normalisation drift and a handle crossing its partner.
       let moving=null, crossed=false;
       if(!db&&da)moving='start';
       else if(!da&&db)moving='end';
       else if(Math.abs(ak-prev.bk)<=1&&Math.abs(bk-prev.ak)>1){moving='start';crossed=true;}
       else if(Math.abs(bk-prev.ak)<=1&&Math.abs(ak-prev.bk)>1){moving='end';crossed=true;}
       else if(db<=2&&da>db)moving='start';
       else if(da<=2&&db>da)moving='end';
       else if(fresh){
         moving=lock.dragEnd|| (distanceTo(ar,pointer)<=distanceTo(br,pointer)?'start':'end');
         lock.inferred++;
       }
       if(moving){
         lock.classified++;
         const moveStart=moving==='start';
         const old=moveStart?prev.a:prev.b, oldKey=moveStart?prev.ak:prev.bk;
         const fixed=moveStart?prev.b:prev.a;
         const oldRect=moveStart?ar:br;
         const raw=moveStart?(crossed?b:a):(crossed?a:b);
         const rawKey=boundaryIndex(d,raw),rawRect=boundaryRect(d,rawKey,moveStart===crossed);
         let point=raw;
         if(fresh&&oldRect){
           lock.freshMoves++;
           if(lock.dragEnd!==moving){
             lock.dragEnd=moving;
             lock.bias=Math.max(-18,Math.min(18,pointer.y-(oldRect.top+oldRect.bottom)/2));
           }
           const nearest=nearestCaret(d,pointer.x,pointer.y-lock.bias,lock);
           if(nearest){
             if(boundaryIndex(d,nearest)!==rawKey){point=nearest;lock.geometry++;}
           }else lock.noCaret++;
         }else{
           lock.noPointer++;
           if(rawRect&&oldRect&&Math.abs(rawRect.top-oldRect.top)>Math.max(rawRect.height,oldRect.height)*3){
             point=old;lock.edgeRejects++;
           }
         }
         // Maintain the stationary handle even if Chromium nudged it by a
         // whitespace/element boundary. Crossing is allowed within the page.
         const pk=boundaryIndex(d,point),fk=moveStart?prev.bk:prev.ak;
         if(pk!==fk){
           const first=pk<fk?point:fixed,last=pk<fk?fixed:point;
           if(!samePoint(a,first)||!samePoint(b,last)){a=first;b=last;corrected=true;}
         }else if(!samePoint(point,raw)){
           a=prev.a;b=prev.b;corrected=true;
         }
       }else{
         lock.unclassified++;
         // A large expansion of both endpoints without drag evidence is
         // suspicious, but leave ordinary double-word/line selection alone.
         const nrA=boundaryRect(d,ak,false),nrB=boundaryRect(d,bk,true);
         const jumped=(old,now)=>old&&now&&Math.abs(now.top-old.top)>Math.max(old.height,now.height)*3;
         if(!fresh&&ak<prev.ak&&bk>prev.bk&& (jumped(ar,nrA)||jumped(br,nrB))){
           a=prev.a;b=prev.b;corrected=true;lock.edgeRejects++;lock.rejectedBoth++;
         }
       }
     }
   }
   if(!corrected){rememberSelection(d,lock,sel);return;}
   const test=d.createRange();
   test.setStart(...a);test.setEnd(...b);
   if(test.collapsed){if(!prev)return;a=prev.a;b=prev.b;}
   lock.updating=true;
   try{
     sel.setBaseAndExtent(...(backwards?b:a),...(backwards?a:b));
     lock.corrections++;
     if(sel.rangeCount&&!sel.isCollapsed)rememberSelection(d,lock,sel);
   }finally{lock.updating=false;}
 }
 function selectionDiagnostics(d){
   const lock=pageLocks.get(d);
   return lock?{page:lock.page,corrections:lock.corrections,edgeRejects:lock.edgeRejects,geometry:lock.geometry,pointerSamples:lock.pointerSamples,moves:lock.moves,bothMoved:lock.bothMoved,equivalent:lock.equivalent,inferred:lock.inferred,classified:lock.classified,unclassified:lock.unclassified,freshMoves:lock.freshMoves,noPointer:lock.noPointer,noCaret:lock.noCaret,rejectedBoth:lock.rejectedBoth}:null;
 }
 function unlockPage(d){
   const old=pageLocks.get(d);
   if(old){
     d.removeEventListener('selectionchange',old.listener);
     d.removeEventListener('pointermove',old.pointerListener,true);
     d.removeEventListener('touchmove',old.pointerListener,true);
     d.removeEventListener('pointerup',old.releaseListener,true);
     d.removeEventListener('touchend',old.releaseListener,true);
     d.removeEventListener('pointercancel',old.releaseListener,true);
     d.removeEventListener('pointerdown',old.downListener,true);
     d.removeEventListener('touchstart',old.downListener,true);
     pageLocks.delete(d);
   }
 }
 function lockPage(d,page){
   unlockPage(d);
   const width=d.documentElement.clientWidth||d.defaultView.innerWidth;
   const bounds=width>0?pageBounds(d,page,width):null;
   if(!bounds){clearSelection(d);return false;}
   const listener=()=>clampPageSelection(d);
   const lock={page,bounds,listener,updating:false,previous:null,pointer:null,corrections:0,edgeRejects:0,geometry:0,pointerSamples:0,lines:null,dragEnd:null,bias:0,moves:0,bothMoved:0,equivalent:0,inferred:0,classified:0,unclassified:0,freshMoves:0,noPointer:0,noCaret:0,rejectedBoth:0};
   lock.pointerListener=e=>{
     const p=e.touches?.[0]||e;
     if(Number.isFinite(p.clientX)&&Number.isFinite(p.clientY)){
       lock.pointer={x:p.clientX,y:p.clientY,time:performance.now()};lock.pointerSamples++;
     }
   };
   lock.releaseListener=()=>{lock.dragEnd=null;};
   lock.downListener=()=>{lock.pointer=null;lock.dragEnd=null;};
   pageLocks.set(d,lock);
   d.addEventListener('selectionchange',listener);
   d.addEventListener('pointermove',lock.pointerListener,true);
   d.addEventListener('touchmove',lock.pointerListener,{capture:true,passive:true});
   d.addEventListener('pointerup',lock.releaseListener,true);
   d.addEventListener('touchend',lock.releaseListener,true);
   d.addEventListener('pointercancel',lock.releaseListener,true);
   d.addEventListener('pointerdown',lock.downListener,true);
   d.addEventListener('touchstart',lock.downListener,true);
   clampPageSelection(d);
   return true;
 }
 function clearSelection(d){d.defaultView.getSelection()?.removeAllRanges();}
 // App-owned selection: no native Chromium selection or popup handles.
 const managed=new WeakMap();
 function managedClear(d,id){
   const state=managed.get(d);
   if(!state||id!=null&&state.id!==id)return false;
   d.defaultView.CSS?.highlights?.delete('dropsauce-active-selection');
   managed.delete(d);return true;
 }
 function managedBounds(d,page){
   const width=d.documentElement.clientWidth||d.defaultView.innerWidth;
   if(page>=0)return pageBounds(d,page,width);
   const idx=index(d),first=character(idx,0),last=character(idx,idx.text.length-1);
   if(!first||!last)return null;
   const r=d.createRange();r.setStart(first.node,first.offset);r.setEnd(last.node,last.offset+1);return r;
 }
 function visibleManagedBounds(d,state,top,height){
   if(state.page>=0)return state.bounds;
   const idx=index(d),range=d.createRange();
   let lo=0,hi=idx.text.length;
   while(lo<hi){
     const m=(lo+hi)>>>1,c=character(idx,m),b=caretRect(d,c.node,c.offset);
     if(!b||b.bottom<=top-24)lo=m+1;else hi=m;
   }
   const first=lo;hi=idx.text.length;
   while(lo<hi){
     const m=(lo+hi)>>>1,c=character(idx,m),b=caretRect(d,c.node,c.offset);
     if(b&&b.top>=top+height+24)hi=m;else lo=m+1;
   }
   if(first>=lo)return null;
   const a=character(idx,first),b=character(idx,lo-1);
   if(!a||!b)return null;
   range.setStart(a.node,a.offset);range.setEnd(b.node,b.offset+1);return range;
 }
 function managedCaret(d,state,x,y,top,height){
   // Ordinary in-text drags use the browser's precise caret when its glyph
   // is actually on the touched line. Only blank space needs line indexing.
   const hit=d.caretRangeFromPoint?.(x,y);
   if(hit&&hit.startContainer.nodeType===3){
     const node=hit.startContainer,raw=node.nodeValue;
     let offset=hit.startOffset;
     if(offset>0&&offset<node.length&&/[\uDC00-\uDFFF]/.test(raw[offset])&&/[\uD800-\uDBFF]/.test(raw[offset-1]))offset--;
     for(const k of [offset,offset-1]){
       if(k<0||k>=node.length)continue;
       const b=caretRect(d,node,k);
       if(b&&y>=b.top-2&&y<=b.bottom+2&&x>=b.left-2&&x<=b.right+2&&state.bounds.comparePoint(node,offset)===0)return [node,offset];
     }
   }
   const w=d.defaultView,key=[w.scrollX,w.scrollY,top,height].join(':');
   if(!state.hit||state.hit.key!==key){
     const bounds=visibleManagedBounds(d,state,top,height);
     if(!bounds)return null;
     state.hit={key,bounds,lines:null};
   }
   return nearestCaret(d,x,y,state.hit);
 }
 function handleGeometry(d,idx,k,end){
   const c=character(idx,k);
   if(!c)return null;
   const r=caretRect(d,c.node,c.offset);
   if(!r)return null;
   // A mixed-direction inline run can disagree with the paragraph's
   // direction. A collapsed range exposes the actual insertion edge.
   const caret=d.createRange();
   const raw=c.node.nodeValue;
   const high=/[\uD800-\uDBFF]/.test(raw[c.offset])&&/[\uDC00-\uDFFF]/.test(raw[c.offset+1]||'');
   const offset=Math.min(c.node.length,c.offset+(end?(high?2:1):0));
   caret.setStart(c.node,offset);caret.collapse(true);
   const line=caret.getBoundingClientRect();
   const rtl=d.defaultView.getComputedStyle(c.node.parentElement).direction==='rtl';
   const edge=(end!==rtl)?r.right:r.left;
   const x=line.height>0&&Math.abs(line.top-r.top)<Math.max(2,r.height*.4)&&line.left>=r.left-2&&line.left<=r.right+2?line.left:edge;
   return {x,top:r.top,bottom:r.bottom,rtl:(end?x<=(r.left+r.right)/2:x>(r.left+r.right)/2)};
 }
 // Range.toString concatenates some adjacent block nodes without a separator.
 // Preserve block boundaries for copy/share while retaining the exact selected
 // characters used by the persistent native offset verification.
 function managedText(d,r,value){
   const idx=index(d),a=value.start.anchor,b=value.end.anchor;
   let lo=0,hi=idx.list.length;
   while(lo<hi){const m=(lo+hi)>>>1,item=idx.list[m];if(item.start+item.offsets.length<=a)lo=m+1;else hi=m;}
   let text='',previous=null;
   for(let i=lo;i<idx.list.length;i++){
     const item=idx.list[i];
     if(item.start>b)break;
     const first=Math.max(0,a-item.start),last=Math.min(item.offsets.length-1,b-item.start);
     if(first>last)continue;
     const node=item.node,block=node.parentElement.closest('p,div,section,article,li,blockquote,h1,h2,h3,h4,h5,h6,pre,td,th');
     if(text&&block!==previous&&!/\s$/.test(text))text+='\n';
     const start=node===r.startContainer?r.startOffset:(first===0?0:item.offsets[first]);
     const stop=node===r.endContainer?r.endOffset:(last===item.offsets.length-1?node.length:item.offsets[last]+1);
     text+=node.nodeValue.slice(start,stop);
     previous=block;
   }
   // Only use formatted extraction if it has precisely the same meaningful
   // characters (e.g. do not lose visible content from ignored node types).
   const normalized=t=>Array.from(t).filter(ch=>!ignored.test(ch)).join('');
   return normalized(text)===normalized(value.text)?text.trim():value.text;
 }
 function managedState(d,id){
   const state=managed.get(d);
   if(!state||state.id!==id)return null;
   const value=rangeValue(d,state.range);
   if(!value)return null;
   const idx=index(d),a=handleGeometry(d,idx,value.start.anchor,false),b=handleGeometry(d,idx,value.end.anchor,true);
   if(!a||!b)return null;
   const rect=state.range.getBoundingClientRect();
   // Range endpoints are in document order even when the moving handle crosses the fixed one.
   const movingSide=state.drag?(boundaryIndex(d,state.drag.fixed)===value.start.anchor?2:1):0;
   return {...value,movingSide,text:managedText(d,state.range,value),handles:{start:a,end:b},bounds:{left:rect.left,top:rect.top,right:rect.right,bottom:rect.bottom}};
 }
 function setManagedRange(d,state,a,b){
   const ak=boundaryIndex(d,a),bk=boundaryIndex(d,b);
   if(ak===bk)return managedState(d,state.id);
   const first=ak<bk?a:b,last=ak<bk?b:a;
   if(state.bounds.comparePoint(...first)!==0||state.bounds.comparePoint(...last)!==0)return managedState(d,state.id);
   const range=d.createRange();range.setStart(...first);range.setEnd(...last);
   const value=rangeValue(d,range);
   if(!value)return managedState(d,state.id);
   state.range=range;
   const idx=index(d),w=d.defaultView,highlight=new w.Highlight();
   const firstNode=character(idx,value.start.anchor).node,lastNode=character(idx,value.end.anchor).node;
   const runs=d.createTreeWalker(range.commonAncestorContainer,NodeFilter.SHOW_TEXT);
   runs.currentNode=firstNode;
   for(let node=firstNode;node;node=runs.nextNode()){
     if(idx.byNode.has(node)||/^\s+$/.test(node.nodeValue)){
       const part=d.createRange();
       part.setStart(node,node===range.startContainer?range.startOffset:0);
       part.setEnd(node,node===range.endContainer?range.endOffset:node.length);
       highlight.add(part);
     }
     if(node===lastNode)break;
   }
   w.CSS.highlights.set('dropsauce-active-selection',highlight);
   return managedState(d,state.id);
 }
 function beginManaged(d,id,x,y,page,top,height){
   const w=d.defaultView;
   if(!w.CSS?.highlights||typeof w.Highlight!=='function')return null;
   const bounds=managedBounds(d,page);
   if(!bounds)return null;
   const idx=index(d),hit=d.caretRangeFromPoint?.(x,y);
   // A browser caret is an insertion point. Check both neighbouring glyphs,
   // including at a wrapped line end, before deciding which word was pressed.
   function touchedGlyph(node,caret){
     if(!idx.byNode.has(node))return -1;
     for(const k of [caret,caret-1]){
       if(k<0||k>=node.length||ignored.test(node.nodeValue[k])||bounds.comparePoint(node,k)!==0)continue;
       const r=caretRect(d,node,k);
       if(r&&r.width>0&&x>=r.left&&x<=r.right&&y>=r.top&&y<=r.bottom)return k;
     }
     return -1;
   }
   let node=hit?.startContainer,offset=touchedGlyph(node,hit?.startOffset);
   if(offset<0){
     // Chromium can return an element or an adjacent inline run in an iframe.
     const visible=visibleManagedBounds(d,{page,bounds},top,height);
     const nearby=visible&&nearestCaret(d,x,y,{bounds:visible});
     if(!nearby)return null;
     node=nearby[0];offset=touchedGlyph(node,nearby[1]);
     if(offset<0)return null;
   }
   // Include adjoining inline text runs (e.g. bionic bold prefixes).
   // Segment around the hit within the nearest block without scanning the
   // whole chapter or treating separate paragraphs as one word.
   const blockOf=n=>n.parentElement.closest('p,div,section,article,li,blockquote,h1,h2,h3,h4,h5,h6,pre,td,th')||d.body;
   const block=blockOf(node),walker=d.createTreeWalker(block,NodeFilter.SHOW_TEXT);
   const runs=[node];let leftLength=0,rightLength=0;
   walker.currentNode=node;
   while(leftLength<128&&runs.length<16){
     const prev=walker.previousNode();
     if(!prev||blockOf(prev)!==block||!idx.byNode.has(prev))break;
     const between=d.createRange();between.setStart(prev,prev.length);between.setEnd(runs[0],0);
     if(between.cloneContents().querySelector('br,hr,img'))break;
     runs.unshift(prev);leftLength+=prev.length;
     if(/\s$/.test(prev.nodeValue))break;
   }
   walker.currentNode=node;
   while(rightLength<128&&runs.length<32){
     const next=walker.nextNode();
     if(!next||blockOf(next)!==block||!idx.byNode.has(next))break;
     const between=d.createRange();between.setStart(runs[runs.length-1],runs[runs.length-1].length);between.setEnd(next,0);
     if(between.cloneContents().querySelector('br,hr,img'))break;
     runs.push(next);rightLength+=next.length;
     if(/^\s/.test(next.nodeValue))break;
   }
   const combined=runs.map(n=>n.nodeValue).join(''),hitOffset=leftLength+offset;
   let a=hitOffset,b=hitOffset+1;
   if(typeof Intl.Segmenter==='function'){
     const segments=new Intl.Segmenter(undefined,{granularity:'word'}).segment(combined);
     const part=segments.containing(hitOffset);
     if(part?.isWordLike){a=part.index;b=a+part.segment.length;}
     else{
       const glyph=new Intl.Segmenter(undefined,{granularity:'grapheme'}).segment(combined).containing(hitOffset);
       if(glyph){a=glyph.index;b=a+glyph.segment.length;}
     }
   }else{
     while(a>0&&!/\s/.test(combined[a-1]))a--;
     while(b<combined.length&&!/\s/.test(combined[b]))b++;
   }
   function at(n,end){
     for(const run of runs){
       if(n<run.length||(end&&n===run.length))return [run,n];
       n-=run.length;
     }
     const last=runs[runs.length-1];return [last,last.length];
   }
   const first=at(a,false),last=at(b,true);
   const start=bounds.comparePoint(...first)<0?[bounds.startContainer,bounds.startOffset]:first;
   const end=bounds.comparePoint(...last)>0?[bounds.endContainer,bounds.endOffset]:last;
   const range=d.createRange();range.setStart(...start);range.setEnd(...end);
   if(!rangeValue(d,range))return null;
   managedClear(d,null);clearSelection(d);unlockPage(d);
   const state={id,page,bounds,range,hit:null,drag:null};
   managed.set(d,state);
   return setManagedRange(d,state,start,end);
 }
 function dragManaged(d,id,side,x,y,top,height){
   const state=managed.get(d);
   if(!state||state.id!==id)return null;
   if(!state.drag||state.drag.side!==side){
     const r=state.range;
     state.drag={side,fixed:side===1?[r.endContainer,r.endOffset]:[r.startContainer,r.startOffset]};
   }
   const point=managedCaret(d,state,x,y,top,height);
   return point?setManagedRange(d,state,point,state.drag.fixed):managedState(d,id);
 }
 function endManagedDrag(d,id){
   const state=managed.get(d);
   if(state?.id===id){state.drag=null;return managedState(d,id);}
   return null;
 }
 function allManaged(d,id){
   const state=managed.get(d);
   if(!state||state.id!==id)return null;
   state.drag=null;
   return setManagedRange(d,state,[state.bounds.startContainer,state.bounds.startOffset],[state.bounds.endContainer,state.bounds.endOffset]);
 }

 // CSS Custom Highlight ranges paint without changing text nodes, line breaks,
 // iframe measurements or the persistent reading-position index.
 // Older WebViews can paint the same ranges using inline spans. Wrap individual
 // text runs so a range crossing a link or emphasis keeps its original markup.
 const inlineMarks=new WeakMap();
 function decorateInline(d,items){
   const previous=inlineMarks.get(d)||[],parents=new Set();
   for(const mark of previous){
     if(!mark.parentNode)continue;
     parents.add(mark.parentNode);
     mark.replaceWith(...mark.childNodes);
   }
   for(const parent of parents)parent.normalize();
   cache.delete(d);
   const intervals=new Map(),idx=index(d);
   for(const item of items){
     const range=textRange(d,item.start,item.end,item.text);
     if(!range)continue;
     const first=idx.list.indexOf(idx.byNode.get(range.startContainer));
     const last=idx.list.indexOf(idx.byNode.get(range.endContainer));
     for(let i=first;i>=0&&i<=last;i++){
       const node=idx.list[i].node;
       const start=i===first?range.startOffset:0,end=i===last?range.endOffset:node.length;
       if(!intervals.has(node))intervals.set(node,[]);
       intervals.get(node).push([start,end]);
     }
   }
   const marks=[];
   for(const [node,parts] of intervals){
     const merged=[];
     for(const part of parts.sort((a,b)=>a[0]-b[0])){
       const last=merged[merged.length-1];
       if(last&&last[1]>=part[0])last[1]=Math.max(last[1],part[1]);
       else merged.push(part);
     }
     for(const [start,end] of merged.reverse()){
       if(end<=start)continue;
       if(end<node.length)node.splitText(end);
       const text=start?node.splitText(start):node;
       const span=d.createElement('span');
       span.setAttribute('data-dropsauce-decoration','');
       text.replaceWith(span);span.appendChild(text);marks.push(span);
     }
   }
   inlineMarks.set(d,marks);cache.delete(d);
 }
 function decorate(d,bookmarks,spoken){
   const w=d.defaultView,registry=w.CSS?.highlights;
   const previous=painted.get(d),marksKey=JSON.stringify(bookmarks||[]),spokenKey=JSON.stringify(spoken||null);
   if(!registry||typeof w.Highlight!=='function'){
     if(previous?.marks!==marksKey||previous?.spoken!==spokenKey){
       decorateInline(d,[...(bookmarks||[]),...(spoken?[spoken]:[])]);
       painted.set(d,{marks:marksKey,spoken:spokenKey});
     }
     return true;
   }
   const paint=(name,items)=>{
     const group=new w.Highlight();
     for(const item of items||[]){
       const r=textRange(d,item.start,item.end,item.text);
       if(r)group.add(r);
     }
     if(group.size)registry.set(name,group);else registry.delete(name);
   };
   if(previous?.marks!==marksKey)paint('dropsauce-bookmark',bookmarks);
   if(previous?.spoken!==spokenKey)paint('dropsauce-spoken',spoken?[spoken]:[]);
   painted.set(d,{marks:marksKey,spoken:spokenKey});
   return true;
 }
 function followAnchor(d,n,quote,x,y,width,height,paged){
   const point=locate(d,n,quote);
   if(!point)return null;
   if(paged)return {page:Math.max(0,Math.floor((point.x+d.defaultView.scrollX+1)/width))};
   if(point.y>=y&&point.y<y+height-2)return null;
   return {y:Math.max(0,point.y+d.defaultView.scrollY-height/3)};
 }
 function follow(d,item,x,y,width,height,paged){
   if(!item)return null;
   const r=textRange(d,item.start,item.end,item.text);
   if(!r)return null;
   const rect=Array.from(r.getClientRects()).find(b=>b.width>0&&b.height>0);
   if(!rect)return null;
   if(paged){
     if(rect.left>=x-1&&rect.left<x+width-1)return null;
     return {page:Math.max(0,Math.floor((rect.left+d.defaultView.scrollX+1)/width))};
   }
   if(rect.top>=y&&rect.bottom<=y+height)return null;
   return {y:Math.max(0,rect.top+d.defaultView.scrollY-height/3)};
 }
 return {capture,locate,pages,invalidate,invalidateGeometry,selection,point,clearSelection,decorate,follow,followAnchor,beginManaged,dragManaged,endManagedDrag,managedState,managedClear,allManaged,lockPage,unlockPage,selectionDiagnostics};
})()
"""
