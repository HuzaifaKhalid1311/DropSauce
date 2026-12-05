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
internal const val PUBLISHER_TEXT_POSITION_SCRIPT = """
(function(){
 const cache=new WeakMap();
 const ignored=/[\s\u200b\u2060\ufeff\u00ad\ufffc]/;
 function invalidate(d){cache.delete(d);}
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
     if(rect.top>=y+h)break;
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
 return {capture,locate,pages,invalidate,invalidateGeometry};
})()
"""
