package org.koitharu.kotatsu.reader.ui.epub

import kotlin.math.roundToInt

/**
 * Align every page, including a partially filled final column, to a complete
 * viewport. The HTML end marker makes the horizontal extent a whole number
 * of pages; using the actual range distributes subpixel device-scale rounding.
 */
internal object PublisherPageGeometry {
	fun count(maxScroll: Int, width: Int): Int =
		if (width <= 0) 1 else (maxScroll.coerceAtLeast(0).toDouble() / width).roundToInt() + 1

	fun offset(page: Int, count: Int, maxScroll: Int): Int =
		if (count <= 1) 0 else
			(maxScroll.coerceAtLeast(0).toDouble() * page.coerceIn(0, count - 1) / (count - 1)).roundToInt()

	fun index(position: Double, count: Int): Int =
		(position.coerceIn(0.0, 1.0) * (count - 1).coerceAtLeast(0)).roundToInt()

	fun fraction(page: Int, count: Int): Double =
		if (count <= 1) 0.0 else page.coerceIn(0, count - 1).toDouble() / (count - 1)
}

/** Reserve the final right margin without adding a flow element or another column. */
internal const val PUBLISHER_PAGE_END_SCRIPT = """
(function(paged,nativeWidth,nativeHeight){
 const root=document.documentElement;
 root.style.setProperty('--dropsauce-native-pixel',(1/window.devicePixelRatio)+'px');
 document.getElementById('__dropsauce_page_end')?.remove();
 let viewport=document.querySelector('meta[name="viewport" i]');
 if(!root.hasAttribute('data-dropsauce-page-links')){
   root.setAttribute('data-dropsauce-page-links','');
   document.addEventListener('click',event=>{
     const link=event.target.closest?.('a[href]');
     if(!link)return;
     const url=new URL(link.getAttribute('href'),document.baseURI);
     if(!url.hash||url.href.split('#')[0]!==location.href.split('#')[0])return;
     let id;
     try{id=decodeURIComponent(url.hash.slice(1));}catch(e){return;}
     const rect=document.getElementById(id)?.getClientRects()[0];
     if(!rect)return;
     event.preventDefault();
     if(!root.style.getPropertyValue('--dropsauce-page-width')){
       window.scrollBy(0,rect.top-(window.innerHeight-Math.min(rect.height,window.innerHeight))/2);
       return;
     }
     const w=root.clientWidth;
     if(w>0)window.scrollTo(Math.floor((rect.left+window.scrollX+1)/w)*w,0);
   });
 }
 if(!paged){
   root.style.removeProperty('--dropsauce-page-height');
   root.style.removeProperty('--dropsauce-page-width');
   if(viewport?.hasAttribute('data-dropsauce-viewport-created'))viewport.remove();
   else if(viewport?.hasAttribute('data-dropsauce-original-viewport')){
     viewport.setAttribute('content',viewport.getAttribute('data-dropsauce-original-viewport'));
     viewport.removeAttribute('data-dropsauce-original-viewport');
   }
   return 0;
 }
 // On mobile, innerWidth/innerHeight can expand when horizontal columns
 // overflow and trigger shrink-to-fit. Lock the layout viewport, then use
 // the Android view's aspect ratio to size exactly one screen of text.
 if(!viewport){
   viewport=document.createElementNS('http://www.w3.org/1999/xhtml','meta');
   viewport.setAttribute('name','viewport');
   viewport.setAttribute('data-dropsauce-viewport-created','');
   (document.head||root).appendChild(viewport);
 }else if(!viewport.hasAttribute('data-dropsauce-viewport-created')&&!viewport.hasAttribute('data-dropsauce-original-viewport')){
   viewport.setAttribute('data-dropsauce-original-viewport',viewport.getAttribute('content')||'');
 }
 const content='width=device-width,initial-scale=1,minimum-scale=1,maximum-scale=2.5,user-scalable=yes';
 if(viewport.getAttribute('content')!==content)viewport.setAttribute('content',content);
 const width=root.clientWidth;
 if(width<=0)return 0;
 const height=nativeWidth>0&&nativeHeight>0?Math.floor(width*nativeHeight/nativeWidth):root.clientHeight;
 root.style.setProperty('--dropsauce-page-width',width+'px','important');
 root.style.setProperty('--dropsauce-page-height',Math.max(1,height)+'px','important');
 const count=Math.max(1,Math.ceil((root.scrollWidth-1)/width));
 const marker=document.createElementNS('http://www.w3.org/1999/xhtml','div');
 marker.id='__dropsauce_page_end';
 marker.setAttribute('aria-hidden','true');
 marker.style.cssText='position:absolute!important;left:'+(count*width-1)+'px!important;top:0!important;width:1px!important;height:1px!important;min-width:0!important;min-height:0!important;margin:0!important;padding:0!important;border:0!important;pointer-events:none!important;visibility:hidden!important;';
 root.appendChild(marker);
 return count;
})
"""
