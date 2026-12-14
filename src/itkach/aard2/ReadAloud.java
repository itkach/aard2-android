package itkach.aard2;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.util.Log;
import android.webkit.ValueCallback;
import android.widget.Toast;

import androidx.core.os.LocaleListCompat;

import org.json.JSONArray;
import org.json.JSONException;

import java.text.BreakIterator;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Reads an article aloud with the device's text-to-speech engine, a sentence at
// a time (see readaloud.js), starting from the first sentence on screen. Each
// part of a sentence is spoken in the voice for its language (see
// SpeechLanguages), or in the engine's default voice when it has none or the
// engine has no voice for it. The
// sentence being spoken is highlighted, and in it the word, where the engine
// reports words, and the page follows it until the reader scrolls away.
// Android's speech has no pause: pausing stops
// the engine and remembers the sentence, and reading goes on from a sentence
// again. At the end of the article reading pauses, to go on from the
// beginning. Speech is at a speed relative to the rate set in the system's
// text-to-speech settings. Main thread only.
class ReadAloud {

    static final int IDLE = 0;
    static final int PLAYING = 1;
    static final int PAUSED = 2;

    interface Listener {
        void onStateChanged(int state);
    }

    private static final String TAG = ReadAloud.class.getSimpleName();

    // How many sentences past the one being spoken are queued with the engine,
    // so it moves on to the next one without a gap.
    private static final int LOOKAHEAD = 3;

    private static class Sentence {
        final String text;
        final String lang;
        final int paragraph;
        List<SpeechLanguages.Segment> segments;

        Sentence(String text, String lang, int paragraph) {
            this.text = text;
            this.lang = lang;
            this.paragraph = paragraph;
        }
    }

    private final Context context;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());

    private TextToSpeech tts;
    private boolean ttsReady;
    private Voice defaultVoice;
    // The locale for each lang tag seen, null where the engine has no voice.
    private final Map<String, Locale> locales = new HashMap<>();
    // The lang of the last sentence queued, so the voice is set only when it
    // changes.
    private String queuedLang;

    private int state = IDLE;
    // The page being read; null when idle.
    private ArticleWebView webView;
    // Tells callbacks of utterances queued before the last start, stop or pause
    // apart from current ones.
    private int session;
    private List<Sentence> sentences = new ArrayList<>();
    // The sentence being spoken, or where reading paused.
    private int current;
    // Whether reading paused at the end of the article.
    private boolean ended;
    // The next sentence to queue with the engine.
    private int next;
    // Tells the callbacks of the last collect() apart from earlier ones.
    private int collection;
    // Whether the page's sentences are being collected.
    private boolean collecting;
    // Relative to the system's speech rate: 1 is that rate, 0.5 half of it.
    private float speed = 1f;

    ReadAloud(Context context, Listener listener) {
        this.context = context;
        this.listener = listener;
    }

    int getState() {
        return state;
    }

    // Sets the speed relative to the system's speech rate. The engine takes a
    // new rate only for text queued after it, so the sentence being spoken
    // starts over at the new speed.
    void setSpeed(float speed) {
        if (this.speed == speed) {
            return;
        }
        this.speed = speed;
        if (state == PLAYING && !sentences.isEmpty()) {
            playFrom(current);
        }
    }

    // Reads the page from the first sentence on screen.
    void start(ArticleWebView webView) {
        stop();
        this.webView = webView;
        // A new page in it is a new article; the one being read is gone.
        webView.setOnPageStarted(this::stop);
        setState(PLAYING);
        if (tts == null) {
            tts = new TextToSpeech(context.getApplicationContext(), this::onInit);
        } else if (ttsReady) {
            collect();
        }
    }

    void pause() {
        if (state != PLAYING) {
            return;
        }
        session++;
        if (ttsReady) {
            tts.stop();
        }
        setState(PAUSED);
    }

    // Goes on from where reading paused if that's on screen, or from the
    // beginning if it paused at the end; else from the first sentence on screen.
    void resume() {
        if (state != PAUSED) {
            return;
        }
        setState(PLAYING);
        if (sentences.isEmpty()) {
            // Paused before the article's sentences were in: reading starts
            // when they are.
            if (ttsReady && !collecting) {
                collect();
            }
            return;
        }
        int resumed = session;
        js("'isVisible', " + current, value -> {
            if (session != resumed) {
                return;
            }
            if ("true".equals(value)) {
                playFrom(ended ? 0 : current);
            } else {
                playFromFirstVisible();
            }
        });
    }

    // Scrolls back to the sentence being read, or where reading paused, so
    // reading goes on from there.
    void reveal() {
        js("'reveal'", null);
    }

    void skipForward() {
        if (state == IDLE || sentences.isEmpty()) {
            return;
        }
        int paragraph = sentences.get(current).paragraph;
        for (int i = current + 1; i < sentences.size(); i++) {
            if (sentences.get(i).paragraph != paragraph) {
                playFrom(i);
                return;
            }
        }
        end();
    }

    // To the start of the paragraph being read, or of the one before if reading
    // is at its start already.
    void skipBack() {
        if (state == IDLE || sentences.isEmpty()) {
            return;
        }
        int start = paragraphStart(current);
        playFrom(start == current && start > 0 ? paragraphStart(start - 1) : start);
    }

    // Pauses at the last sentence.
    private void end() {
        session++;
        if (ttsReady) {
            tts.stop();
        }
        current = sentences.size() - 1;
        ended = true;
        highlight(current, -1, -1);
        setState(PAUSED);
    }

    void stop() {
        if (state == IDLE) {
            return;
        }
        js("'clear'", null);
        webView.setOnPageStarted(null);
        webView = null;
        session++;
        collection++;
        collecting = false;
        if (ttsReady) {
            tts.stop();
        }
        sentences = new ArrayList<>();
        current = 0;
        next = 0;
        ended = false;
        setState(IDLE);
    }

    void shutdown() {
        stop();
        if (tts != null) {
            tts.shutdown();
            tts = null;
            ttsReady = false;
        }
    }

    private void setState(int state) {
        if (this.state != state) {
            this.state = state;
            listener.onStateChanged(state);
        }
    }

    private void js(String args, ValueCallback<String> callback) {
        if (webView != null) {
            webView.evaluateJavascript(Application.jsReadAloud + "(" + args + ")", callback);
        }
    }

    private int paragraphStart(int i) {
        int paragraph = sentences.get(i).paragraph;
        while (i > 0 && sentences.get(i - 1).paragraph == paragraph) {
            i--;
        }
        return i;
    }

    private void onInit(int status) {
        if (tts == null) {
            return;
        }
        if (status != TextToSpeech.SUCCESS) {
            Log.w(TAG, "Text-to-speech initialization failed: " + status);
            tts.shutdown();
            tts = null;
            Toast.makeText(context, R.string.msg_tts_unavailable, Toast.LENGTH_LONG).show();
            stop();
            return;
        }
        ttsReady = true;
        defaultVoice = tts.getDefaultVoice();
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override
            public void onStart(String utteranceId) {
                main.post(() -> onUtteranceStart(utteranceId));
            }

            @Override
            public void onRangeStart(String utteranceId, int start, int end, int frame) {
                main.post(() -> onUtteranceRange(utteranceId, start, end));
            }

            @Override
            public void onDone(String utteranceId) {
                main.post(() -> onUtteranceDone(utteranceId));
            }

            @Override
            @SuppressWarnings("deprecation")  // the abstract one; onError(String, int) delegates to it
            public void onError(String utteranceId) {
                main.post(() -> onUtteranceError(utteranceId));
            }
        });
        if (state == PLAYING) {
            collect();
        }
    }

    private void collect() {
        int mine = ++collection;
        collecting = true;
        js("'collect'", value -> {
            if (collection != mine) {
                return;
            }
            List<Sentence> collected = parseSentences(value);
            if (collected.isEmpty()) {
                Toast.makeText(context, R.string.msg_nothing_to_read, Toast.LENGTH_SHORT).show();
                stop();
                return;
            }
            Context appContext = context.getApplicationContext();
            List<String> userLangs = userLangs();
            Util.runAsync(() -> {
                segment(collected, SpeechLanguages.platformDetector(appContext), userLangs);
                return collected;
            }, segmented -> {
                if (collection != mine) {
                    return;
                }
                collecting = false;
                if (segmented == null) {
                    stop();
                    return;
                }
                sentences = segmented;
                if (state == PLAYING) {
                    playFromFirstVisible();
                }
            });
        });
    }

    private static List<String> userLangs() {
        LocaleListCompat locales = LocaleListCompat.getAdjustedDefault();
        List<String> langs = new ArrayList<>();
        for (int i = 0; i < locales.size(); i++) {
            langs.add(locales.get(i).toLanguageTag());
        }
        return langs;
    }

    private static void segment(List<Sentence> sentences, SpeechLanguages.Detector detector,
                                List<String> userLangs) {
        List<String> texts = new ArrayList<>();
        List<String> langs = new ArrayList<>();
        for (Sentence sentence : sentences) {
            texts.add(sentence.text);
            langs.add(sentence.lang);
        }
        Map<Integer, String> scriptLangs = SpeechLanguages.resolve(texts, langs, detector, userLangs);
        for (Sentence sentence : sentences) {
            sentence.segments = SpeechLanguages.segments(sentence.text, sentence.lang, scriptLangs);
        }
    }

    private static List<Sentence> parseSentences(String json) {
        List<Sentence> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(json);
            for (int i = 0; i < array.length(); i++) {
                JSONArray s = array.getJSONArray(i);
                result.add(new Sentence(s.getString(0), languageTag(s.getString(1)), s.getInt(2)));
            }
        } catch (JSONException e) {
            Log.w(TAG, "Unexpected read-aloud sentences: " + json, e);
        }
        return result;
    }

    // lang as a well-formed language tag, or "" if it names no language, as
    // with "und" or a malformed one. Underscores, as in "en_US", are taken for
    // hyphens.
    static String languageTag(String lang) {
        Locale locale = Locale.forLanguageTag(lang.replace('_', '-'));
        return locale.getLanguage().isEmpty() ? "" : locale.toLanguageTag();
    }

    private void playFromFirstVisible() {
        int requested = session;
        js("'firstVisible'", value -> {
            if (session != requested) {
                return;
            }
            int first = 0;
            try {
                first = Integer.parseInt(value);
            } catch (NumberFormatException e) {
                Log.w(TAG, "Unexpected first visible sentence: " + value);
            }
            playFrom(Math.max(0, Math.min(first, sentences.size() - 1)));
        });
    }

    private void playFrom(int i) {
        if (!ttsReady || sentences.isEmpty()) {
            return;
        }
        session++;
        tts.stop();
        queuedLang = null;
        ended = false;
        current = i;
        next = i;
        applySpeed();
        highlightStart(i);
        while (next <= i + LOOKAHEAD && next < sentences.size()) {
            enqueue();
        }
        setState(PLAYING);
    }

    // A rate set by the app replaces the system's rather than scaling it, so
    // the system's is read each time, in case it changed. The system's is in
    // hundredths, 100 being the normal rate, which it is when never set.
    private void applySpeed() {
        int systemRate = Settings.Secure.getInt(context.getContentResolver(),
                Settings.Secure.TTS_DEFAULT_RATE, 100);
        tts.setSpeechRate(systemRate / 100f * speed);
    }

    private void highlight(int sentence, int from, int to) {
        js("'highlight', " + sentence + ", " + from + ", " + to, null);
    }

    // Highlights a sentence reading starts from, scrolling it into view.
    private void highlightStart(int sentence) {
        js("'highlight', " + sentence + ", -1, -1, true", null);
    }

    // Queues sentence number next, a segment at a time in its voice, in pieces
    // the engine accepts, with ids "session/sentence/offset of the piece in the
    // sentence/1 if the first piece/1 if the last piece". A sentence with
    // nothing to say is queued as a moment of silence, so it's gone through
    // like the others.
    private void enqueue() {
        Sentence sentence = sentences.get(next);
        List<SpeechLanguages.Segment> segments = sentence.segments;
        if (segments.isEmpty()) {
            tts.playSilentUtterance(1, TextToSpeech.QUEUE_ADD, session + "/" + next + "/0/1/1");
        }
        int max = TextToSpeech.getMaxSpeechInputLength();
        for (int s = 0; s < segments.size(); s++) {
            SpeechLanguages.Segment segment = segments.get(s);
            Locale locale = selectVoice(segment.lang);
            List<String> pieces = split(sentence.text.substring(segment.start, segment.end), locale, max);
            int offset = segment.start;
            for (int p = 0; p < pieces.size(); p++) {
                boolean first = s == 0 && p == 0;
                boolean last = s == segments.size() - 1 && p == pieces.size() - 1;
                String id = session + "/" + next + "/" + offset + "/" + (first ? 1 : 0) + "/" + (last ? 1 : 0);
                tts.speak(pieces.get(p), TextToSpeech.QUEUE_ADD, null, id);
                offset += pieces.get(p).length();
            }
        }
        next++;
    }

    // Sets the voice for a sentence's lang, which the engine applies to the text
    // queued after this. Returns the locale the text is split by.
    private Locale selectVoice(String lang) {
        Locale locale = lang.isEmpty() ? null : locales.get(lang);
        if (!lang.isEmpty() && !locales.containsKey(lang)) {
            Locale candidate = Locale.forLanguageTag(lang);
            if (tts.isLanguageAvailable(candidate) >= TextToSpeech.LANG_AVAILABLE) {
                locale = candidate;
            } else {
                Toast.makeText(context,
                        context.getString(R.string.msg_tts_no_voice, candidate.getDisplayName()),
                        Toast.LENGTH_SHORT).show();
            }
            locales.put(lang, locale);
        }
        boolean changed = !lang.equals(queuedLang);
        queuedLang = lang;
        if (locale != null) {
            if (changed) {
                tts.setLanguage(locale);
            }
            return locale;
        }
        if (defaultVoice != null) {
            if (changed) {
                tts.setVoice(defaultVoice);
            }
            return defaultVoice.getLocale();
        }
        if (changed) {
            tts.setLanguage(Locale.getDefault());
        }
        return Locale.getDefault();
    }

    // Splits text longer than the engine takes in one go at sentence
    // boundaries, cutting a sentence that is itself too long.
    static List<String> split(String text, Locale locale, int max) {
        List<String> pieces = new ArrayList<>();
        if (text.length() <= max) {
            pieces.add(text);
            return pieces;
        }
        BreakIterator sentences = BreakIterator.getSentenceInstance(locale);
        sentences.setText(text);
        StringBuilder piece = new StringBuilder();
        int start = sentences.first();
        for (int end = sentences.next(); end != BreakIterator.DONE; start = end, end = sentences.next()) {
            String sentence = text.substring(start, end);
            if (piece.length() + sentence.length() > max && piece.length() > 0) {
                pieces.add(piece.toString());
                piece.setLength(0);
            }
            while (sentence.length() > max) {
                pieces.add(sentence.substring(0, max));
                sentence = sentence.substring(max);
            }
            piece.append(sentence);
        }
        if (piece.length() > 0) {
            pieces.add(piece.toString());
        }
        return pieces;
    }

    // {sentence, offset of the piece, 1 if the first piece, 1 if the last piece}
    // of a current utterance, or null for one queued before the last start,
    // stop or pause.
    private int[] parseId(String utteranceId) {
        String[] parts = utteranceId == null ? new String[0] : utteranceId.split("/");
        if (parts.length != 5 || !parts[0].equals(String.valueOf(session)) || state != PLAYING) {
            return null;
        }
        return new int[]{Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                Integer.parseInt(parts[3]), Integer.parseInt(parts[4])};
    }

    private void onUtteranceStart(String utteranceId) {
        int[] id = parseId(utteranceId);
        if (id == null || id[2] != 1) {
            return;
        }
        current = id[0];
        highlight(current, -1, -1);
        while (next <= current + LOOKAHEAD && next < sentences.size()) {
            enqueue();
        }
    }

    private void onUtteranceRange(String utteranceId, int start, int end) {
        int[] id = parseId(utteranceId);
        if (id != null) {
            highlight(id[0], id[1] + start, id[1] + end);
        }
    }

    private void onUtteranceDone(String utteranceId) {
        int[] id = parseId(utteranceId);
        if (id != null && id[0] == sentences.size() - 1 && id[3] == 1) {
            end();
        }
    }

    private void onUtteranceError(String utteranceId) {
        if (parseId(utteranceId) != null) {
            Log.w(TAG, "Text-to-speech failed on " + utteranceId);
            stop();
        }
    }
}
