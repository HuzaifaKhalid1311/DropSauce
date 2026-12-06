package org.koitharu.kotatsu.reader.ui.epub

/**
 * Keep the original chapter content and character offsets intact. Mark standalone
 * separator paragraphs once, and insert a display-only heading when one is missing.
 * CSS switches the enhancements on/off, without having to reload the EPUB.
 */
internal const val PUBLISHER_READING_ENHANCEMENTS_SCRIPT = """
(function(root,title){
  if(root.hasAttribute('data-dropsauce-enhancements-scanned'))return;
  root.setAttribute('data-dropsauce-enhancements-scanned','true');
  const doc=root.ownerDocument, ns='http://www.w3.org/1999/xhtml';
  const text=e=>e.textContent.replace(/[\s\u200B\uFEFF]+/g,' ').trim();
  // Some EPUBs put the noteref after the paragraph that already contains
  // its printed superscript. The printed number and the note ID can differ.
  for(const link of root.querySelectorAll('a[href^="#"]')){
    const type=link.getAttribute('epub:type')||link.getAttributeNS('http://www.idpf.org/2007/ops','type')||'';
    if(!type.split(/\s+/).includes('noteref')||!/^\[note\s+\d+\]$/i.test(text(link)))continue;
    const paragraph=link.previousElementSibling;
    if(paragraph?.localName!=='p'||!doc.getElementById(link.getAttribute('href').slice(1)))continue;
    const walker=doc.createTreeWalker(paragraph,NodeFilter.SHOW_TEXT);
    const markers=[];
    while(walker.nextNode()){
      const node=walker.currentNode;
      if(node.parentElement.closest('a'))continue;
      for(const match of node.data.matchAll(/([\p{L}\p{M}\p{N}-]+?)([⁰¹²³⁴⁵⁶⁷⁸⁹]+)(?![⁰¹²³⁴⁵⁶⁷⁸⁹])/gu)){
        markers.push({node,offset:match.index,length:match[1].length,marker:match[2]});
      }
    }
    if(markers.length!==1)continue;
    const {node,offset,length,marker}=markers[0];
    const word=node.splitText(offset);
    word.splitText(length+marker.length);
    link.setAttribute('aria-label',text(link));
    link.setAttribute('data-dropsauce-inline-note','');
    link.textContent='';
    word.replaceWith(link);
    link.appendChild(word);
  }
  const normalize=s=>s.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu,' ').trim();
  for(const block of root.querySelectorAll('p,div,center')){
    if(!/^[=*_━-](?:\s*[=*_━-])+$/.test(text(block)))continue;
    if(block.closest('pre,code,svg,math,table,nav,blockquote,aside,figure,a'))continue;
    if(block.querySelector('p,div,center,br,hr,img,svg,math,video,a,button,input,table'))continue;
    block.setAttribute('data-dropsauce-scene-break','true');
  }
  title=(title||'').trim();
  if(!title||/^(?:cover|title page|copyright|table of contents|contents|toc|navigation)(?:\s*\(\d+\))?$/i.test(title))return;
  const wanted=normalize(title);
  if(!wanted)return;
  // Inspect only the beginning of a document. A title repeated later in the
  // story must not cause the real chapter heading to disappear.
  const beginning=Array.from(root.querySelectorAll('h1,h2,h3,h4,h5,h6,p,div,center'))
    .filter(e=>!e.querySelector('h1,h2,h3,h4,h5,h6,p,div,center')&&text(e).length>0)
    .slice(0,4);
  const number=s=>s.match(/^(?:chapter|ch)\s+(\d+)(?:\s|$)/)?.[1];
  if(beginning.some(e=>{
    const actual=normalize(text(e));
    return actual===wanted || (actual.length<180 && number(actual)!=null && number(actual)===number(wanted)
      && (/^h[1-6]$/.test(e.localName)||actual.split(' ').length<=16));
  }))return;
  // Do not add a heading to pure artwork/blank pages.
  if(!beginning.some(e=>/[\p{L}\p{N}]/u.test(text(e))))return;
  const heading=doc.createElementNS(ns,'h2');
  heading.setAttribute('data-dropsauce-chapter-heading','true');
  heading.textContent=title;
  root.insertBefore(heading,root.firstChild);
})
"""

internal const val PUBLISHER_CHAPTER_HEADING_HIDDEN_CSS =
	"body [data-dropsauce-chapter-heading=true]{display:none!important;}"

internal const val PUBLISHER_CHAPTER_HEADING_SHOWN_CSS =
	"body [data-dropsauce-chapter-heading=true]{display:block!important;position:static!important;" +
		"font-family:inherit!important;font-size:1.25em!important;font-weight:700!important;" +
		"text-align:center!important;text-indent:0!important;line-height:1.4!important;" +
		"margin:1.1em 0 1.8em!important;padding:0!important;break-after:avoid;break-inside:avoid;}"

internal const val PUBLISHER_SCENE_BREAK_CSS =
	"body [data-dropsauce-scene-break=true]{display:block!important;position:static!important;" +
		"font-size:0!important;line-height:0!important;text-indent:0!important;" +
		"height:auto!important;min-height:0!important;margin:1.3rem 0!important;padding:0!important;" +
		"border:0!important;background:none!important;break-inside:avoid;}" +
		"body [data-dropsauce-scene-break=true] *{display:none!important;}" +
		"body [data-dropsauce-scene-break=true]::before{content:none!important;}" +
		"body [data-dropsauce-scene-break=true]::after{content:''!important;display:block!important;" +
		"width:80%!important;max-width:80%!important;height:0!important;margin:0 auto!important;" +
		"padding:0!important;border:0!important;border-top:1px solid currentColor!important;opacity:.7;}"
