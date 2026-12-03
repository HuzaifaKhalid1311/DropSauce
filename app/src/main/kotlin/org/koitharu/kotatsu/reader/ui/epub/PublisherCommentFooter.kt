package org.koitharu.kotatsu.reader.ui.epub

/**
 * Mark only explicitly labelled chapter-comment links, without removing nodes.
 * A standalone paragraph flanked by two rules is a common EPUB comment footer.
 * Keeping the DOM intact lets the reader restore it immediately when requested.
 */
internal const val PUBLISHER_COMMENT_FOOTER_SCRIPT = """
(function(root){
  if(root.hasAttribute('data-dropsauce-comment-scan'))return;
  root.setAttribute('data-dropsauce-comment-scan','true');
  const mark=e=>e.setAttribute('data-dropsauce-comment-footer','true');
  const norm=s=>s.replace(/\s+/g,' ').trim();
  for(const a of root.querySelectorAll('a[href]')){
    const label=norm(a.textContent).replace(/^\[\s*|\s*\]$/g,'').toLowerCase();
    if(label!=='click to read chapter comments')continue;
    if(!/#comments$/i.test(a.getAttribute('href').trim()))continue;
    mark(a);
    const p=a.parentElement;
    if(!p||p.localName!=='p'||p.children.length!==1||norm(p.textContent)!==norm(a.textContent))continue;
    mark(p);
    const before=p.previousElementSibling,after=p.nextElementSibling;
    if(before?.localName==='hr'&&after?.localName==='hr'){mark(before);mark(after);}
  }
})
"""

internal const val PUBLISHER_HIDE_COMMENT_FOOTER_CSS =
    "[data-dropsauce-comment-footer=true]{display:none!important;}"
