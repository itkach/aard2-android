(function(command, index, from, to, reveal){
  // Read-aloud support for ReadAloud.java, which calls this with a command:
  //   'collect' - splits the article's text into sentences and returns them as
  //     [[text, lang, paragraph], ...]. Text is taken per block element
  //     (paragraph, list item, heading, table cell...) and language: a passage
  //     marked with a different lang attribute is split off from the text
  //     around it, so it can be spoken in its own voice. Sentences come from the
  //     browser's own segmentation for that language; paragraph numbers the
  //     block, or the line in it, a sentence starts in. Text that isn't
  //     rendered - display: none, visibility: hidden, the content of a closed
  //     <details> - is left out, and so are note references (see isNoteRef).
  //   'firstVisible' - the number of the first sentence on screen, or the last
  //     sentence if the screen is past them all.
  //   'isVisible' - whether sentence number index is on screen.
  //   'highlight' - highlights sentence number index, and in it the text from
  //     from to to (offsets in the sentence's text) if from isn't negative.
  //     The page follows the highlight, scrolling to keep it in view, as long
  //     as what was highlighted before is in view: once the reader scrolls it
  //     away, the page is theirs. With reveal, the page follows regardless,
  //     scrolling no more than it takes.
  //   'reveal' - scrolls the highlight into view, no more than it takes.
  //   'clear' - removes the highlights.
  var SENTENCE = 'aard2-reading-sentence';
  var WORD = 'aard2-reading-word';
  var state = window.$aard2ReadAloud || (window.$aard2ReadAloud = {runs: [], sentences: []});
  // state.followed is the range the page scrolls to keep in view: the
  // highlighted sentence, or the word in a sentence taller than most of the
  // screen.

  // The DOM position of offset in a run's text. At the end of a text node
  // and the start of the next one is the same offset; atEnd picks the former,
  // so a range ending there doesn't reach into the next node. An offset in a
  // line break between nodes is at the start of the node after it.
  function position(run, offset, atEnd) {
    for (var k = 0; k < run.nodes.length; k++) {
      var start = run.starts[k];
      var end = start + run.nodes[k].length;
      if (atEnd ? offset <= end : offset < end) {
        return [run.nodes[k], Math.max(0, offset - start)];
      }
    }
    var last = run.nodes[run.nodes.length - 1];
    return [last, last.length];
  }

  // The range of sentence i, or of its text from start to end.
  function sentenceRange(i, start, end) {
    var sentence = state.sentences[i];
    var run = state.runs[sentence.run];
    if (start === undefined || start < 0) {
      start = 0;
      end = sentence.map.length;
    }
    start = Math.max(0, Math.min(start, sentence.map.length - 1));
    end = Math.max(start + 1, Math.min(end, sentence.map.length));
    var a = position(run, sentence.map[start], false);
    var b = position(run, sentence.map[end - 1] + 1, true);
    var range = document.createRange();
    range.setStart(a[0], a[1]);
    range.setEnd(b[0], b[1]);
    return range;
  }

  // What's on screen, in the coordinates of getBoundingClientRect(). That's
  // the visual viewport: the WebView's layout viewport (innerHeight) can
  // reach past its edges.
  function visibleArea() {
    var v = window.visualViewport;
    return v ? {top: v.offsetTop, height: v.height}
        : {top: 0, height: window.innerHeight};
  }

  function onScreen(rect) {
    var s = visibleArea();
    return rect.bottom > s.top && rect.top < s.top + s.height && (rect.width || rect.height);
  }

  // Whether rect is on screen whole, and above the bottom 15%, which the
  // read-aloud controls cover.
  function inView(rect) {
    var s = visibleArea();
    return rect.top >= s.top && rect.bottom <= s.top + s.height * 0.85;
  }

  // Scrolls rect to a fifth down the screen unless it's in view. Minimal
  // scrolls just far enough instead: to have it in view, but its top no
  // higher than the top of the screen.
  function keepInView(rect, minimal) {
    if (!inView(rect)) {
      var s = visibleArea();
      var by = rect.top - s.top - s.height * 0.2;
      if (minimal) {
        by = Math.min(rect.top - s.top, Math.max(0, rect.bottom - (s.top + s.height * 0.85)));
      }
      window.scrollBy({top: by, behavior: 'smooth'});
    }
  }

  // The CSS Custom Highlight API marks a range without touching the DOM. Older
  // WebViews lack it; reading then goes on without highlights.
  function canHighlight() {
    return window.CSS && CSS.highlights && window.Highlight;
  }

  if (command === 'clear') {
    if (canHighlight()) {
      CSS.highlights.delete(SENTENCE);
      CSS.highlights.delete(WORD);
    }
    state.followed = null;
    return;
  }

  if (command === 'reveal') {
    if (state.followed) {
      keepInView(state.followed.getBoundingClientRect(), true);
    }
    return;
  }

  if (command === 'firstVisible') {
    var top = visibleArea().top;
    for (var v = 0; v < state.sentences.length; v++) {
      if (sentenceRange(v).getBoundingClientRect().bottom > top) {
        return v;
      }
    }
    return Math.max(0, state.sentences.length - 1);
  }

  if (command === 'isVisible') {
    return !!state.sentences[index] && !!onScreen(sentenceRange(index).getBoundingClientRect());
  }

  if (command === 'highlight') {
    if (!state.sentences[index]) {
      return;
    }
    var following = reveal || !state.followed || inView(state.followed.getBoundingClientRect());
    var sentence = sentenceRange(index);
    var word = from >= 0 ? sentenceRange(index, from, to) : null;
    if (canHighlight()) {
      if (!document.getElementById(SENTENCE)) {
        var style = document.createElement('style');
        style.id = SENTENCE;
        // The sentence is tinted, keeping the page's text color. The word is
        // solid with its own text color, so it reads in light and dark styles.
        style.textContent =
            '::highlight(' + SENTENCE + '){background-color: rgba(255, 193, 7, 0.2); color: inherit}' +
            '::highlight(' + WORD + '){background-color: rgb(255, 193, 7); color: black}';
        (document.head || document.documentElement).appendChild(style);
      }
      CSS.highlights.set(SENTENCE, new Highlight(sentence));
      if (word) {
        CSS.highlights.set(WORD, new Highlight(word));
      } else {
        CSS.highlights.delete(WORD);
      }
    }
    state.followed = word && sentence.getBoundingClientRect().height > visibleArea().height * 0.6
        ? word : sentence;
    if (following) {
      keepInView(state.followed.getBoundingClientRect(), reveal);
    }
    return;
  }

  // collect
  var SKIP = {SCRIPT: 1, STYLE: 1, NOSCRIPT: 1, TEMPLATE: 1};
  var blocks = new Map();
  var visible = new Map();

  function isBlock(el) {
    var cached = blocks.get(el);
    if (cached === undefined) {
      var display = getComputedStyle(el).display;
      cached = display.indexOf('inline') !== 0 && display !== 'contents';
      blocks.set(el, cached);
    }
    return cached;
  }

  function blockOf(el) {
    while (el !== document.body && !isBlock(el)) {
      el = el.parentElement;
    }
    return el;
  }

  // checkVisibility() covers everything that hides content, including
  // content-visibility: hidden, which is how a closed <details> hides its
  // content; without it, fall back to whether the element has boxes at all.
  function isVisible(el) {
    var cached = visible.get(el);
    if (cached === undefined) {
      cached = el.checkVisibility
          // visibilityProperty was checkVisibilityCSS before Chrome 121
          ? el.checkVisibility({visibilityProperty: true, checkVisibilityCSS: true})
          : el.getClientRects().length > 0 && getComputedStyle(el).visibility !== 'hidden';
      visible.set(el, cached);
    }
    return cached;
  }

  var noteRefs = new Map();

  function isInPageLink(a) {
    return !!a && !!a.hash && a.href.split('#')[0] === location.href.split('#')[0];
  }

  function isSuperscript(el) {
    return el.tagName === 'SUP' || getComputedStyle(el).verticalAlign === 'super';
  }

  // A reference to a footnote, citation and the like: what DPUB-ARIA marks
  // role="doc-noteref", and what such references look like without it - a
  // superscript link to elsewhere in the page (with nothing to say around it
  // but brackets and such), or such a link with superscript text. Spoken they
  // are just numbers interrupting the sentence.
  function isNoteRef(el) {
    var cached = noteRefs.get(el);
    if (cached === undefined) {
      cached = false;
      if ((el.getAttribute('role') || '').split(/\s+/).indexOf('doc-noteref') >= 0) {
        cached = true;
      } else if (isSuperscript(el)) {
        if (isInPageLink(el.closest('a[href]'))) {
          cached = true;
        } else {
          var links = Array.from(el.querySelectorAll('a[href]'));
          if (links.length && links.every(isInPageLink)) {
            var rest = el.textContent;
            links.forEach(function (a) { rest = rest.replace(a.textContent, ''); });
            cached = !/[\p{L}\p{N}]/u.test(rest);
          }
        }
      }
      noteRefs.set(el, cached);
    }
    return cached;
  }

  function inNoteRef(el, block) {
    for (; el && el !== block; el = el.parentElement) {
      if (isNoteRef(el)) {
        return true;
      }
    }
    return false;
  }

  function langOf(el) {
    var marked = el.closest('[lang]');
    return marked ? marked.lang : '';
  }

  // Whether newlines in el's text are line breaks; where white-space
  // collapses them, they're spaces.
  var keepsNewlines = new Map();

  function isPreformatted(el) {
    var cached = keepsNewlines.get(el);
    if (cached === undefined) {
      cached = /^(pre|pre-wrap|pre-line|break-spaces)$/.test(getComputedStyle(el).whiteSpace);
      keepsNewlines.set(el, cached);
    }
    return cached;
  }

  // Text is gathered into runs of the same block and lang, with a newline for
  // each <br>, which isn't in any text node, so run.starts has gaps there.
  // Whitespace between elements, as in <b>cat</b> <i>dog</i>, goes into the
  // run it's in, whatever its lang, keeping the words around it apart.
  var runs = [];
  var current = null;
  var walker = document.createTreeWalker(document.body,
      NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
  for (var node = walker.nextNode(); node; node = walker.nextNode()) {
    if (node.nodeType === Node.ELEMENT_NODE) {
      if (node.tagName === 'BR' && current && current.block === blockOf(node)
          && isVisible(node)) {
        current.text += '\n';
      }
      continue;
    }
    var parent = node.parentElement;
    if (!parent || SKIP[parent.tagName] || !isVisible(parent)) {
      continue;
    }
    var block = blockOf(parent);
    if (inNoteRef(parent, block)) {
      continue;
    }
    var lang = langOf(parent);
    if (!node.nodeValue.trim()) {
      if (!current || current.block !== block) {
        continue;
      }
    } else if (!current || current.block !== block || current.lang !== lang) {
      current = {block: block, lang: lang, nodes: [], starts: [], text: ''};
      runs.push(current);
    }
    current.starts.push(current.text.length);
    current.nodes.push(node);
    current.text += isPreformatted(parent) ? node.nodeValue
        : node.nodeValue.replace(/[\r\n]/g, ' ');
  }

  var segmenters = {};
  function segment(text, lang) {
    if (!window.Intl || !Intl.Segmenter) {
      return [{segment: text, index: 0}];
    }
    var segmenter = segmenters[lang];
    if (!segmenter) {
      try {
        segmenter = new Intl.Segmenter(lang || undefined, {granularity: 'sentence'});
      } catch (e) {
        segmenter = new Intl.Segmenter(undefined, {granularity: 'sentence'});
      }
      segmenters[lang] = segmenter;
    }
    return Array.from(segmenter.segment(text));
  }

  var sentences = [];
  var result = [];
  // A paragraph is a block, or a line of one: a sentence after a line break
  // starts a new one. lineBreak is whether there's been one since the last
  // sentence in the block, said whether the paragraph has a sentence yet.
  var paragraph = -1;
  var block = null;
  var lineBreak = false;
  var said = false;
  runs.forEach(function (run, r) {
    if (run.block !== block) {
      block = run.block;
      paragraph++;
      lineBreak = false;
      said = false;
    }
    // Where the run's last sentence ends.
    var end = 0;
    // A line break ends a sentence, unless the next line starts with a
    // lowercase letter: then it's a line wrapped in the middle of one. Same
    // length, so offsets in it are offsets in run.text.
    var flat = run.text.replace(/\r/g, ' ').replace(/\n(?=[^\S\n]*\p{Ll})/gu, ' ');
    segment(flat, run.lang).forEach(function (s) {
      // The sentence's text with whitespace collapsed, and for each of its
      // characters the offset in the run's text it comes from.
      var text = '';
      var map = [];
      for (var i = 0; i < s.segment.length; i++) {
        var c = s.segment[i];
        if (/\s/.test(c)) {
          if (text && text[text.length - 1] !== ' ') {
            text += ' ';
            map.push(s.index + i);
          }
        } else {
          text += c;
          map.push(s.index + i);
        }
      }
      if (text[text.length - 1] === ' ') {
        text = text.slice(0, -1);
        map.pop();
      }
      // Nothing to say in only punctuation or symbols.
      if (!/[\p{L}\p{N}]/u.test(text)) {
        return;
      }
      if (run.text.slice(end, map[0]).indexOf('\n') >= 0) {
        lineBreak = true;
      }
      if (lineBreak && said) {
        paragraph++;
      }
      lineBreak = false;
      said = true;
      end = map[map.length - 1] + 1;
      sentences.push({run: r, map: map});
      result.push([text, run.lang, paragraph]);
    });
    if (run.text.indexOf('\n', end) >= 0) {
      lineBreak = true;
    }
  });
  state.runs = runs;
  state.sentences = sentences;
  state.followed = null;
  return result;
})
