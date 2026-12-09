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
  //     An image or formula with an aria-label is read as its label (see
  //     labelOf).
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
  var READING = 'data-aard2-reading';
  var state = window.$aard2ReadAloud || (window.$aard2ReadAloud = {runs: [], sentences: []});
  // state.followed is the range the page scrolls to keep in view: the
  // highlighted sentence, or the word in a sentence taller than most of the
  // screen. state.marked are the elements marked as being read (see mark).
  // state.observer keeps the collected nodes up to date (see collect).

  // What an element that's an image or a formula says, its aria-label, if it
  // has one: that's what a screen reader reads in place of its content.
  // MathJax's formulas are labelled this way with their spoken form.
  function labelOf(el) {
    var role = (el.getAttribute('role') || '').split(/\s+/)[0];
    return (role === 'img' || role === 'math') && (el.getAttribute('aria-label') || '').trim();
  }

  // The DOM position at the start of node, or with atEnd at its end.
  function edge(node, atEnd) {
    if (node.nodeType === Node.TEXT_NODE) {
      return [node, atEnd ? node.length : 0];
    }
    var i = Array.prototype.indexOf.call(node.parentNode.childNodes, node);
    return [node.parentNode, atEnd ? i + 1 : i];
  }

  // The DOM position of offset in a run's text. At the end of a text node
  // and the start of the next one is the same offset; atEnd picks the former,
  // so a range ending there doesn't reach into the next node. An offset in a
  // line break between nodes is at the start of the node after it.
  // An element read as its label (see labelOf) is gone through whole: an
  // offset in its label is before it, or after it with atEnd. If the node
  // has left the page, with nothing taking its place (see collect), the
  // position is at the end of the node before it, or the start of the one
  // after.
  function position(run, offset, atEnd) {
    var k = 0;
    while (k < run.nodes.length - 1 && (atEnd ? offset > run.ends[k] : offset >= run.ends[k])) {
      k++;
    }
    var node = run.nodes[k];
    if (node.isConnected) {
      return node.nodeType === Node.TEXT_NODE
          ? [node, Math.max(0, Math.min(offset - run.starts[k], node.length))]
          : edge(node, atEnd);
    }
    for (var j = k - 1; j >= 0; j--) {
      if (run.nodes[j].isConnected) {
        return edge(run.nodes[j], true);
      }
    }
    for (j = k + 1; j < run.nodes.length; j++) {
      if (run.nodes[j].isConnected) {
        return edge(run.nodes[j], false);
      }
    }
    return [run.block, 0];
  }

  // Where sentence i's text, or its text from start to end, is in its run's
  // text: [start, end].
  function offsets(sentence, start, end) {
    if (start === undefined || start < 0) {
      start = 0;
      end = sentence.map.length;
    }
    start = Math.max(0, Math.min(start, sentence.map.length - 1));
    end = Math.max(start + 1, Math.min(end, sentence.map.length));
    return [sentence.map[start], sentence.map[end - 1] + 1];
  }

  // The range of sentence i, or of its text from start to end.
  function sentenceRange(i, start, end) {
    var sentence = state.sentences[i];
    var run = state.runs[sentence.run];
    var o = offsets(sentence, start, end);
    var a = position(run, o[0], false);
    var b = position(run, o[1], true);
    var range = document.createRange();
    range.setStart(a[0], a[1]);
    range.setEnd(b[0], b[1]);
    return range;
  }

  // ::highlight paints only text, which a rendered formula or an image has
  // none of, so the elements read as their label in sentence i, and in its
  // text from from to to, are marked with an attribute instead.
  function mark(i, from, to) {
    unmark();
    var sentence = state.sentences[i];
    var run = state.runs[sentence.run];
    var spans = [['sentence', offsets(sentence)]];
    if (from >= 0) {
      spans.push(['word', offsets(sentence, from, to)]);
    }
    spans.forEach(function (span) {
      for (var k = 0; k < run.nodes.length; k++) {
        var el = run.nodes[k];
        if (el.nodeType === Node.ELEMENT_NODE && el.isConnected
            && run.starts[k] < span[1][1] && run.ends[k] > span[1][0]) {
          markOne(el, span[0]);
        }
      }
    });
  }

  // Marks el as in the sentence or the word being read: READING is kind, and
  // 'whole' for an inline element on one line, which is then marked as a box
  // around all of it. A formula MathJax draws can be taller than the line,
  // and an inline element's background covers only the line's height. In
  // other elements - inline ones broken across lines, which a box would
  // move, and blocks, as wide as the page - the SVGs or images are marked.
  function markOne(el, kind) {
    var whole = el.getAttribute(READING) ? / whole$/.test(el.getAttribute(READING))
        : getComputedStyle(el).display === 'inline' && el.getClientRects().length === 1;
    el.setAttribute(READING, kind + (whole ? ' whole' : ''));
    state.marked.push(el);
  }

  function unmark() {
    (state.marked || []).forEach(function (el) { el.removeAttribute(READING); });
    state.marked = [];
  }

  function unobserve() {
    if (state.observer) {
      state.observer.disconnect();
      state.observer = null;
    }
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
  // WebViews lack it; reading then goes on without highlights, other than
  // those of the elements read as their label (see mark).
  function canHighlight() {
    return window.CSS && CSS.highlights && window.Highlight;
  }

  if (command === 'clear') {
    if (canHighlight()) {
      CSS.highlights.delete(SENTENCE);
      CSS.highlights.delete(WORD);
    }
    unmark();
    unobserve();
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
    if (!document.getElementById(SENTENCE)) {
      var style = document.createElement('style');
      style.id = SENTENCE;
      // The sentence is tinted, keeping the page's text color. The word is
      // solid with its own text color, so it reads in light and dark styles;
      // MathJax draws formulas in the text color too. See markOne for how
      // elements read as their label are marked.
      var sentenceMarked = '[' + READING + '~=sentence]';
      var wordMarked = '[' + READING + '~=word]';
      var inLines = ':not([' + READING + '~=whole])';
      style.textContent =
          '::highlight(' + SENTENCE + '){background-color: rgba(255, 193, 7, 0.2); color: inherit}' +
          '::highlight(' + WORD + '){background-color: rgb(255, 193, 7); color: black}' +
          sentenceMarked + ',' + sentenceMarked + inLines + ' > svg,' + sentenceMarked + inLines + ' > img' +
          '{background-color: rgba(255, 193, 7, 0.2)}' +
          wordMarked + ',' + wordMarked + inLines + ' > svg,' + wordMarked + inLines + ' > img' +
          '{background-color: rgb(255, 193, 7); color: black}' +
          '[' + READING + '~=whole]{display: inline-block}' +
          '[' + READING + ']' + inLines + ':has(> svg, > img){background-color: transparent}';
      (document.head || document.documentElement).appendChild(style);
    }
    mark(index, from, to);
    if (canHighlight()) {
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
  unobserve();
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

  // Text is gathered into runs of the same block and lang: text nodes, and
  // the labels of elements read as their label, whose content is left out.
  // run.starts and run.ends are where each node's text is in the run's.
  // places has where each element read as its label is: [run, node].
  // There's a newline for each <br>, which isn't in any of them.
  // Whitespace between elements, as in <b>cat</b> <i>dog</i>, goes into the
  // run it's in, whatever its lang, keeping the words around it apart.
  var runs = [];
  var places = new Map();
  var current = null;
  var walker = document.createTreeWalker(document.body,
      NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, function (node) {
        return node.parentElement && labelOf(node.parentElement)
            ? NodeFilter.FILTER_REJECT : NodeFilter.FILTER_ACCEPT;
      });
  for (var node = walker.nextNode(); node; node = walker.nextNode()) {
    var isText = node.nodeType === Node.TEXT_NODE;
    if (!isText && node.tagName === 'BR') {
      if (current && current.block === blockOf(node) && isVisible(node)) {
        current.text += '\n';
      }
      continue;
    }
    var label = isText ? '' : labelOf(node);
    var el = isText ? node.parentElement : node;
    if (!el || !isText && !label || SKIP[el.tagName] || !isVisible(el)) {
      continue;
    }
    var block = blockOf(el);
    if (inNoteRef(el, block)) {
      continue;
    }
    var lang = langOf(el);
    var text = label ? ' ' + label + ' '
        : isPreformatted(el) ? node.nodeValue : node.nodeValue.replace(/[\r\n]/g, ' ');
    if (!text.trim()) {
      if (!current || current.block !== block) {
        continue;
      }
    } else if (!current || current.block !== block || current.lang !== lang) {
      current = {block: block, lang: lang, nodes: [], starts: [], ends: [], text: ''};
      runs.push(current);
    }
    if (label) {
      places.set(node, [runs.length - 1, current.nodes.length]);
    }
    current.nodes.push(node);
    current.starts.push(current.text.length);
    current.text += text;
    current.ends.push(current.text.length);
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

  // Elements read as their label can be replaced after they're collected:
  // MathJax replaces a formula's element with the rendered formula, labelled
  // the same, and reading can start before it's done. When a mutation
  // removes a collected element and adds one with the same label, the new
  // one takes its place, and its mark if it has one.
  state.observer = new MutationObserver(function (records) {
    records.forEach(function (record) {
      record.removedNodes.forEach(function (gone) {
        var place = places.get(gone);
        var added = place && Array.prototype.find.call(record.addedNodes, function (node) {
          return node.nodeType === Node.ELEMENT_NODE && labelOf(node) === labelOf(gone);
        });
        if (added) {
          places.delete(gone);
          places.set(added, place);
          runs[place[0]].nodes[place[1]] = added;
          if (gone.hasAttribute(READING)) {
            markOne(added, gone.getAttribute(READING).split(' ')[0]);
          }
        }
      });
    });
  });
  state.observer.observe(document.body, {childList: true, subtree: true});
  return result;
})
