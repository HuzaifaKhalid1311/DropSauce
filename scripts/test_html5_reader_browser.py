#!/usr/bin/env python3
"""Optional desktop Chromium regression tests for the actual Kotlin-embedded DOM code.

Run from the repository root with Python Playwright installed:
    python -m playwright install chromium
    python scripts/test_html5_reader_browser.py
Set CHROMIUM_EXECUTABLE to use an installed Chromium instead.
Android popup-window delivery, WebView compositing and fling physics still need device tests.
"""
import os
import re
import unittest
from pathlib import Path
from playwright.sync_api import sync_playwright

ROOT = Path(__file__).resolve().parents[1]
EPUB = ROOT / "app/src/main/kotlin/org/koitharu/kotatsu/reader/ui/epub"

def script(file, constant):
    text = (EPUB / file).read_text(encoding="utf-8")
    marker = constant + ' = """'
    return text.split(marker, 1)[1].split('"""', 1)[0]

class ReaderBrowserTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.playwright = sync_playwright().start()
        options = {"headless": True}
        if os.environ.get("CHROMIUM_EXECUTABLE"):
            options["executable_path"] = os.environ["CHROMIUM_EXECUTABLE"]
        cls.browser = cls.playwright.chromium.launch(**options)
        cls.position = script("PublisherReadingPosition.kt", "PUBLISHER_TEXT_POSITION_SCRIPT")

    @classmethod
    def tearDownClass(cls):
        cls.browser.close()
        cls.playwright.stop()

    def setUp(self):
        self.page = self.browser.new_page(viewport={"width": 360, "height": 280})
        self.page.set_content(
            "<!doctype html><style>html,body{margin:0;padding:0}"
            "body{width:360px;height:280px;column-count:1;column-gap:0;column-fill:auto;"
            "font:16px/24px serif}p{margin:0 12px;height:24px;white-space:nowrap}</style>"
            + "".join(f"<p>Line {i:02d} unique phrase here.</p>" for i in range(32))
        )
        self.page.evaluate("window.p = " + self.position)

    def tearDown(self):
        self.page.close()

    def evaluate(self, code):
        return self.page.evaluate(code)

    def test_native_pixel_dimensions_at_different_webview_densities(self):
        geometry = script("PublisherPageGeometry.kt", "PUBLISHER_PAGE_END_SCRIPT")
        for density in (2, 3):
            with self.subTest(density=density):
                page = self.browser.new_page(viewport={"width": 360, "height": 700},
                                             device_scale_factor=density)
                try:
                    page.set_content("<style>body{margin:0;padding-left:calc(45 * var(--dropsauce-native-pixel));"
                                     "font-size:calc(36 * var(--dropsauce-native-pixel));"
                                     "line-height:calc(67 * var(--dropsauce-native-pixel))}</style><p>Text</p>")
                    page.evaluate("window.paginate=" + geometry)
                    for paged in (True, False):
                        measured = page.evaluate("""paged=>{
                            window.paginate(paged,360*devicePixelRatio,700*devicePixelRatio);
                            const s=getComputedStyle(document.body);
                            return [s.paddingLeft,s.fontSize,s.lineHeight].map(v=>parseFloat(v)*devicePixelRatio);
                        }""", paged)
                        for value, expected in zip(measured, (45, 36, 67)):
                            self.assertAlmostEqual(value, expected, places=2)
                finally:
                    page.close()

    def test_scroll_history_inside_artwork_uses_fraction_until_text_is_near(self):
        self.page.set_content("<style>*{margin:0}img{display:block;width:100%;height:520px}"
                              "p{font:16px/24px serif}</style><img alt=''><p>First caption</p>")
        self.page.evaluate("window.p = " + self.position)
        anchors = self.evaluate("""() => [280,400,520].map(y =>
            p.capture(document,0,y,360,280,false).anchor)""")
        self.assertEqual(anchors, [-1, -1, 0])

    def test_box_followed_by_prose_has_matching_paragraph_gaps(self):
        source = (EPUB / "EpubReaderFragment.kt").read_text()
        rule = re.search(r'append\("(body :where\(fieldset[^"]+)"\)', source).group(1)
        for paged in (False, True):
            with self.subTest(paged=paged):
                layout = "height:600px;column-count:1;column-fill:auto;" if paged else ""
                self.page.set_content("<style>body{" + layout + "}p{margin:0 0 24px}"
                                      + rule.replace("$paragraphGap", "24px") + "</style>"
                                      "<p>Before</p><fieldset><h3>Message</h3><p>Contents</p>"
                                      "</fieldset><p>After</p>")
                gaps = self.evaluate("""() => {
                    const box=document.querySelector('fieldset'), rect=box.getBoundingClientRect();
                    return [rect.top-box.previousElementSibling.getBoundingClientRect().bottom,
                        box.nextElementSibling.getBoundingClientRect().top-rect.bottom];
                }""")
                self.assertEqual(gaps, [24, 24])

    def test_detached_epub_note_uses_printed_marker_and_original_target(self):
        self.page.set_content(
            '<p>See term².</p><a epub:type="noteref" href="#note3">[NOTE 3]</a>'
            '<p>Illustration</p><a epub:type="noteref" href="#note4">[NOTE 4]</a>'
            '<aside id="note3">Explanation</aside><aside id="note4">Credit</aside>'
        )
        enhance = script("PublisherReadingEnhancements.kt", "PUBLISHER_READING_ENHANCEMENTS_SCRIPT")
        self.evaluate("(" + enhance + ")(document.body,'')")
        self.assertEqual(self.page.locator('p a[href="#note3"]').inner_text(), "term²")
        self.assertEqual(self.page.locator("p").first.inner_text(), "See term².")
        self.assertEqual(self.page.locator('a[href="#note4"]').inner_text(), "[NOTE 4]")

    def test_reopen_across_chapter_boundary_waits_for_visible_neighbour(self):
        host = script("PublisherScrollDocument.kt", "PUBLISHER_SCROLL_SCRIPT")
        for name, file in (
            ("PUBLISHER_TEXT_POSITION_SCRIPT", "PublisherReadingPosition.kt"),
            ("PUBLISHER_COMMENT_FOOTER_SCRIPT", "PublisherCommentFooter.kt"),
            ("PUBLISHER_READING_ENHANCEMENTS_SCRIPT", "PublisherReadingEnhancements.kt"),
        ):
            host = host.replace("${" + name + "}", script(file, name))
        chapter = "<!doctype html><body>" + "<p>A line of text.</p>" * 60 + "</body>"
        waiting = []

        def serve(route):
            if route.request.url.endswith("/next"):
                waiting.append(route)
            else:
                route.fulfill(content_type="text/html", body=chapter if route.request.url.endswith("/first")
                              else "<!doctype html><body></body>")

        self.page.route("https://reader.test/**", serve)
        self.page.goto("https://reader.test/host")
        self.evaluate(host)
        self.evaluate("""dsReader.init(['https://reader.test/first','https://reader.test/next'],
                       ['',''],0,.97,'body{margin:0}','#fff',false)""")
        self.page.wait_for_function("""()=>{const p=dsReader.snapshot();
            return !p.ready && document.querySelectorAll('iframe').length===2}""")
        self.assertFalse(self.evaluate("dsReader.snapshot().ready"))
        waiting[0].fulfill(content_type="text/html", body=chapter)
        self.page.wait_for_function("dsReader.snapshot().ready")
        first_visible = self.evaluate("dsReader.snapshot(true,true)")
        self.assertEqual(first_visible["chapter"], 0)
        self.assertTrue(first_visible["debug"]["nextReady"])
        self.assertAlmostEqual(first_visible["fraction"], .97, places=2)

    def test_selection_inside_page_and_multiline(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[2].firstChild,0,a[4].firstChild,7);
            if(!p.lockPage(document,0))return false;
            const before=s.toString(),r=p.selection(document);
            return !!r && r.text===before.trim() && r.start.anchor<r.end.anchor;
        }""")
        self.assertTrue(result)

    def test_margin_teleport_rejects_distant_page_start(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[7].firstChild,4,a[7].firstChild,15);
            if(!p.lockPage(document,0))return null;
            const initial=s.toString();
            s.setBaseAndExtent(a[0].firstChild,0,a[7].firstChild,15);
            p.selection(document);
            return {initial,actual:s.toString(),stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertGreaterEqual(result["stats"]["edgeRejects"], 1)

    def test_reverse_selection_cannot_cross_page(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[17].firstChild,10,a[7].firstChild,2);
            if(!p.lockPage(document,0))return false;
            p.selection(document);
            const r=s.getRangeAt(0);
            return Array.from(r.getClientRects()).every(b=>b.left<360.5)
                && s.anchorNode===r.endContainer;
        }""")
        self.assertTrue(result)

    def test_unlock_releases_page_lock(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[3].firstChild,1,a[4].firstChild,8);
            p.lockPage(document,0);p.unlockPage(document);
            s.setBaseAndExtent(a[3].firstChild,1,a[17].firstChild,8);
            const r=p.selection(document);
            return r && r.text.includes('Line 16') && p.selectionDiagnostics(document)===null;
        }""")
        self.assertTrue(result)

    def test_style_only_change_keeps_text_anchor(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[3].firstChild,1,a[3].firstChild,8);
            const before=p.selection(document);
            document.body.style.fontSize='20px';
            p.invalidateGeometry(document);
            const after=p.selection(document);
            return before && after && before.start.anchor===after.start.anchor
                && before.end.anchor===after.end.anchor;
        }""")
        self.assertTrue(result)

    def test_highlights_do_not_change_layout(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[3].firstChild,0,a[4].firstChild,8);
            const selected=p.selection(document),root=document.documentElement;
            const before=[root.scrollWidth,root.scrollHeight,document.body.textContent];
            if(!p.decorate(document,[selected],null))return false;
            const count=CSS.highlights.get('dropsauce-bookmark')?.size;
            const same=before[0]===root.scrollWidth && before[1]===root.scrollHeight
                && before[2]===document.body.textContent;
            p.decorate(document,[],null);
            return count===1 && same && !CSS.highlights.has('dropsauce-bookmark');
        }""")
        self.assertTrue(result)

    def test_older_webview_highlight_and_speech_keep_inline_links_and_offsets(self):
        self.page.set_content('<p>Before <a href="#next">linked text</a> after.</p>')
        self.page.evaluate("window.p = " + self.position)
        result = self.evaluate("""() => {
            Object.defineProperty(window,'Highlight',{value:undefined});
            const para=document.querySelector('p'),link=para.querySelector('a'),sel=getSelection();
            sel.setBaseAndExtent(para.firstChild,3,link.firstChild,6);
            const mark=p.selection(document);
            sel.setBaseAndExtent(link.firstChild,0,para.lastChild,4);
            const spoken=p.selection(document),text=para.textContent;
            p.decorate(document,[mark],spoken);
            const painted=link.querySelector('[data-dropsauce-decoration]')?.textContent;
            p.decorate(document,[mark],null);
            const retained=link.querySelector('[data-dropsauce-decoration]')?.textContent;
            p.decorate(document,[],null);
            sel.setBaseAndExtent(para.firstChild,3,link.firstChild,6);
            return [painted,retained,p.selection(document).start.anchor===mark.start.anchor,
                para.textContent===text,link.isConnected,para.querySelectorAll('span').length];
        }""")
        self.assertEqual(result, ["linked text", "linked", True, True, True, 0])

    def test_non_edge_paragraph_teleport_is_rejected(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[8].firstChild,4,a[8].firstChild,15);
            if(!p.lockPage(document,0))return null;
            const initial=s.toString();
            s.setBaseAndExtent(a[2].firstChild,0,a[8].firstChild,15);
            p.selection(document);
            return {initial,actual:s.toString(),stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertGreaterEqual(result["stats"]["edgeRejects"], 1)

    def test_speech_follows_second_page_within_sentence(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[8].firstChild,0,a[14].firstChild,10);
            const sentence=p.selection(document);
            if(!sentence)return null;
            return [p.followAnchor(document,sentence.start.anchor,sentence.start.quote,0,0,360,280,true),
                    p.followAnchor(document,sentence.end.anchor,sentence.end.quote,0,0,360,280,true)];
        }""")
        self.assertEqual(result, [{"page": 0}, {"page": 1}])

    def test_bookmark_range_identity_retained_during_speech(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[3].firstChild,0,a[3].firstChild,7);
            const saved=p.selection(document);
            p.decorate(document,[saved],null);
            const before=CSS.highlights.get('dropsauce-bookmark');
            s.setBaseAndExtent(a[4].firstChild,0,a[4].firstChild,7);
            p.decorate(document,[saved],p.selection(document));
            return before && before===CSS.highlights.get('dropsauce-bookmark')
                && CSS.highlights.get('dropsauce-spoken')?.size===1;
        }""")
        self.assertTrue(result)


    def test_side_margin_maps_to_same_line(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection();
            s.setBaseAndExtent(a[7].firstChild,4,a[7].firstChild,15);
            if(!p.lockPage(document,0))return null;
            const rect=a[7].getBoundingClientRect();
            document.dispatchEvent(new PointerEvent('pointermove',{clientX:1,clientY:(rect.top+rect.bottom)/2,bubbles:true}));
            s.setBaseAndExtent(a[2].firstChild,0,a[7].firstChild,15);
            p.selection(document);
            return {sameLine:s.getRangeAt(0).startContainer===a[7].firstChild,stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertTrue(result["sameLine"])
        self.assertGreaterEqual(result["stats"]["geometry"], 1)


    def test_equivalent_dom_boundary_does_not_hide_moving_endpoint(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection(),n=a[7].firstChild;
            s.setBaseAndExtent(n,4,n,n.length);
            if(!p.lockPage(document,0))return null;
            const initial=s.toString();
            // Chromium may express the end as the containing paragraph's
            // child boundary instead of the last offset in its text node.
            s.setBaseAndExtent(a[1].firstChild,0,a[7],1);
            p.selection(document);
            return {initial,actual:s.toString(),stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertGreaterEqual(result["stats"]["equivalent"], 1)
        self.assertGreaterEqual(result["stats"]["edgeRejects"], 1)

    def test_both_endpoint_changes_preserve_stationary_handle(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection(),n=a[7].firstChild;
            s.setBaseAndExtent(n,4,n,15);
            if(!p.lockPage(document,0))return null;
            const initial=s.toString();
            // The stationary handle shifted by one meaningful character.
            // The moving handle unexpectedly jumped six paragraphs upward.
            s.setBaseAndExtent(a[1].firstChild,0,n,16);
            p.selection(document);
            return {initial,actual:s.toString(),stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertGreaterEqual(result["stats"]["bothMoved"], 1)
        self.assertGreaterEqual(result["stats"]["classified"], 1)

    def test_both_endpoints_teleport_outward_without_pointer(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),s=getSelection(),n=a[6].firstChild;
            s.setBaseAndExtent(n,4,n,15);
            if(!p.lockPage(document,0))return null;
            const initial=s.toString();
            s.setBaseAndExtent(a[1].firstChild,0,a[9].firstChild,20);
            p.selection(document);
            return {initial,actual:s.toString(),stats:p.selectionDiagnostics(document)};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertGreaterEqual(result["stats"]["rejectedBoth"], 1)


    def test_managed_word_has_no_native_selection_and_precise_handles(self):
        result = self.evaluate("""() => {
            const node=document.querySelectorAll('p')[3].firstChild;
            const r=document.createRange();r.setStart(node,9);r.setEnd(node,10);
            const b=r.getBoundingClientRect();
            const value=p.beginManaged(document,17,(b.left+b.right)/2,(b.top+b.bottom)/2,0,0,280);
            return value&&{text:value.text,collapsed:getSelection().isCollapsed,
                highlights:CSS.highlights.get('dropsauce-active-selection')?.size,
                start:value.handles.start,end:value.handles.end};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["text"], "unique")
        self.assertTrue(result["collapsed"])
        self.assertEqual(result["highlights"], 1)
        self.assertLess(result["start"]["x"], result["end"]["x"])

    def test_word_end_and_paragraph_gap(self):
        result = self.evaluate("""() => {
            const lines=document.querySelectorAll('p');
            lines[3].style.marginBottom='30px';
            const glyph=(node,k)=>{
                const r=document.createRange();
                r.setStart(node,k);r.setEnd(node,k+1);
                return r.getBoundingClientRect();
            };
            const end=glyph(lines[3].firstChild,13); // last letter of "unique"
            const x=end.right-end.width/4,y=(end.top+end.bottom)/2;
            const next=glyph(lines[4].firstChild,0);
            const gapY=next.top-5;
            return [0,-1].map(page=>{
                if(page<0){
                    document.body.style.columnCount='auto';
                    document.body.style.height='auto';
                }
                const begin=(cx,cy)=>p.beginManaged(document,22,cx,cy,page,0,280);
                const margin=begin(1,y),gap=begin(x,gapY);
                const word=begin(x,y);
                const drag=p.dragManaged(document,22,2,350,gapY,0,280);
                p.managedClear(document,22);
                return [margin,gap,word?.text,drag?.text];
            });
        }""")
        for margin, gap, word, dragged in result:
            self.assertIsNone(margin)
            self.assertIsNone(gap)
            self.assertEqual(word, "unique")
            self.assertEqual(dragged, "unique phrase here.\nLine 04 unique phrase here.")

    def test_multiline_highlight_paints_only_text_runs(self):
        result = self.evaluate("""() => {
            document.body.style.cssText='columns:auto;height:auto;width:110px';
            document.body.innerHTML='<p>one two three four five</p><p>six</p>';
            for(const el of document.querySelectorAll('p'))
                el.style.cssText='height:auto;white-space:normal;margin:0 0 24px';
            p.invalidate(document);
            const range=document.createRange();
            range.selectNodeContents(document.querySelector('p').firstChild);
            const firstLine=range.getClientRects()[0];
            p.beginManaged(document,31,firstLine.left+3,firstLine.top+5,-1,0,280);
            p.allManaged(document,31);
            return [...CSS.highlights.get('dropsauce-active-selection')].map(run=>({
                text:run.toString(),lines:run.getClientRects().length,
                textOnly:run.commonAncestorContainer.nodeType===Node.TEXT_NODE,
            }));
        }""")
        self.assertEqual([run["text"] for run in result], ["one two three four five", "six"])
        self.assertGreater(result[0]["lines"], 1)
        self.assertTrue(all(run["textOnly"] for run in result))

    def test_managed_drag_margin_stays_on_target_line(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),node=a[5].firstChild;
            const r=document.createRange();r.setStart(node,9);r.setEnd(node,10);
            const b=r.getBoundingClientRect();
            const initial=p.beginManaged(document,18,(b.left+b.right)/2,(b.top+b.bottom)/2,0,0,280);
            if(!initial)return null;
            const target=a[4].getBoundingClientRect();
            const value=p.dragManaged(document,18,1,1,(target.top+target.bottom)/2,0,280);
            return value&&{initial:initial.end.anchor,actual:value.end.anchor,text:value.text};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["initial"], result["actual"])
        self.assertTrue(result["text"].startswith("Line 04"))
        self.assertIn("\n", result["text"])
        self.assertNotIn("Line 00", result["text"])

    def test_managed_crossing_keeps_stationary_endpoint(self):
        result = self.evaluate("""() => {
            const a=document.querySelectorAll('p'),node=a[5].firstChild;
            const r=document.createRange();r.setStart(node,9);r.setEnd(node,10);
            const b=r.getBoundingClientRect();
            const initial=p.beginManaged(document,19,(b.left+b.right)/2,(b.top+b.bottom)/2,0,0,280);
            if(!initial)return null;
            const next=a[7].getBoundingClientRect(),later=a[8].getBoundingClientRect();
            const first=p.dragManaged(document,19,1,150,(next.top+next.bottom)/2,0,280);
            const second=p.dragManaged(document,19,1,150,(later.top+later.bottom)/2,0,280);
            return {fixed:initial.end.anchor+1,first:first.start.anchor,second:second.start.anchor,
                movingSide:second.movingSide,firstEnd:first.end.anchor,secondEnd:second.end.anchor};
        }""")
        self.assertIsNotNone(result)
        self.assertEqual(result["fixed"], result["first"])
        self.assertEqual(result["fixed"], result["second"])
        self.assertGreater(result["secondEnd"], result["firstEnd"])
        self.assertEqual(result["movingSide"], 2)

    def test_managed_select_all_stays_on_page_and_session_isolated(self):
        result = self.evaluate("""() => {
            const n=document.querySelectorAll('p')[3].firstChild,r=document.createRange();
            r.setStart(n,9);r.setEnd(n,10);const b=r.getBoundingClientRect();
            const initial=p.beginManaged(document,20,(b.left+b.right)/2,(b.top+b.bottom)/2,0,0,280);
            if(!initial)return null;
            const all=p.allManaged(document,20);
            const stale=p.managedClear(document,19);
            const active=CSS.highlights.has('dropsauce-active-selection');
            const cleared=p.managedClear(document,20);
            return {text:all.text,stale,active,cleared,remaining:CSS.highlights.has('dropsauce-active-selection')};
        }""")
        self.assertIsNotNone(result)
        self.assertIn("Line 00", result["text"])
        self.assertNotIn("Line 14", result["text"])
        self.assertFalse(result["stale"])
        self.assertTrue(result["active"])
        self.assertTrue(result["cleared"])
        self.assertFalse(result["remaining"])

    def test_managed_selection_across_inline_word_runs(self):
        self.page.evaluate("""() => {
            document.querySelectorAll('p')[2].innerHTML='<b>uni</b>que phrase';
            p.invalidate(document);
        }""")
        result = self.evaluate("""() => {
            const n=document.querySelectorAll('p')[2].querySelector('b').firstChild;
            const r=document.createRange();r.setStart(n,1);r.setEnd(n,2);
            const b=r.getBoundingClientRect();
            return p.beginManaged(document,21,(b.left+b.right)/2,(b.top+b.bottom)/2,0,0,280)?.text;
        }""")
        self.assertEqual(result, "unique")


if __name__ == "__main__":
    unittest.main(verbosity=2)
