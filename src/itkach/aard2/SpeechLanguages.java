package itkach.aard2;

import android.content.Context;
import android.icu.lang.UScript;
import android.icu.util.ULocale;
import android.os.Build;
import android.util.Log;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextLanguage;

import androidx.annotation.RequiresApi;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Which language to speak each part of a text in. Text often mixes languages
// without saying so - a bilingual dictionary entry is English and Russian
// words in turn, with no lang attribute anywhere - and a text-to-speech engine
// given such text reads it all in one voice. What can be told apart reliably is
// the writing system, so text is split where the script changes, and each
// script gets a language: the text's own lang where that's written in the
// script, else one detected for the page. Languages that share a script can't
// be told apart this way. Phonetic transcriptions are left out: the voice says
// the word anyway. Scripts come from the platform's ICU (android.icu, API 24+;
// the app's own ICU4J is stripped of the data for this); before that, text is
// spoken in its lang alone.
final class SpeechLanguages {

    private static final String TAG = SpeechLanguages.class.getSimpleName();

    // How much text language detection is given.
    private static final int SAMPLE_LENGTH = 2000;

    // A part of a text to speak in one language; lang is "" for the engine's
    // default voice.
    static final class Segment {
        final int start;
        final int end;
        final String lang;

        Segment(int start, int end, String lang) {
            this.start = start;
            this.end = end;
            this.lang = lang;
        }

        @Override
        public String toString() {
            return start + "-" + end + ":" + lang;
        }
    }

    // Language identification: the languages text might be in, as BCP 47
    // tags, most likely first.
    interface Detector {
        List<String> detect(String text);
    }

    static final Detector NO_DETECTOR = text -> Collections.emptyList();

    private SpeechLanguages() {
    }

    // The platform's on-device language identification, on Android 10+.
    // Blocks; not for the main thread.
    static Detector platformDetector(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return NO_DETECTOR;
        }
        TextClassificationManager manager = context.getSystemService(TextClassificationManager.class);
        return manager == null ? NO_DETECTOR : textClassifierDetector(manager);
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private static Detector textClassifierDetector(TextClassificationManager manager) {
        return text -> {
            List<String> tags = new ArrayList<>();
            try {
                TextLanguage result = manager.getTextClassifier().detectLanguage(
                        new TextLanguage.Request.Builder(text).build());
                List<ULocale> locales = new ArrayList<>();
                for (int i = 0; i < result.getLocaleHypothesisCount(); i++) {
                    locales.add(result.getLocale(i));
                }
                locales.sort((a, b) -> Float.compare(
                        result.getConfidenceScore(b), result.getConfidenceScore(a)));
                for (ULocale locale : locales) {
                    tags.add(locale.toLanguageTag());
                }
            } catch (RuntimeException e) {
                Log.w(TAG, "Language detection failed", e);
            }
            return tags;
        };
    }

    private static final Map<String, int[]> SCRIPTS = new HashMap<>();

    // Whether lang is written in script.
    static boolean covers(String lang, int script) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || lang.isEmpty() || lang.equals("und")) {
            return false;
        }
        int[] scripts;
        synchronized (SCRIPTS) {
            scripts = SCRIPTS.get(lang);
            if (scripts == null) {
                scripts = UScript.getCode(ULocale.forLanguageTag(lang));
                if (scripts == null) {
                    scripts = new int[0];
                }
                SCRIPTS.put(lang, scripts);
            }
        }
        for (int s : scripts) {
            if (s == script) {
                return true;
            }
        }
        return false;
    }

    // The script of a code point that's a letter of some script, else -1:
    // spaces, punctuation, digits and the like go with the letters around them.
    private static int letterScript(int codePoint) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !Character.isLetter(codePoint)) {
            return -1;
        }
        int script = UScript.getScript(codePoint);
        return script == UScript.COMMON || script == UScript.INHERITED || script == UScript.UNKNOWN
                ? -1 : script;
    }

    // A language for each script in texts that isn't covered by its text's
    // lang: the first one written in the script among those detected for the
    // texts, else among those detected for that script's words alone, else
    // among userLangs. Scripts with none are left out.
    static Map<Integer, String> resolve(List<String> texts, List<String> langs,
                                        Detector detector, List<String> userLangs) {
        StringBuilder all = new StringBuilder();
        Map<Integer, StringBuilder> words = new LinkedHashMap<>();
        // Where the last letter of each script in the current text ends.
        Map<Integer, Integer> wordEnds = new HashMap<>();
        for (int t = 0; t < texts.size(); t++) {
            String text = texts.get(t);
            String lang = langs.get(t);
            boolean uncovered = false;
            wordEnds.clear();
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                int n = Character.charCount(cp);
                int script = letterScript(cp);
                if (script >= 0 && !covers(lang, script)) {
                    uncovered = true;
                    StringBuilder sample = words.get(script);
                    if (sample == null) {
                        sample = new StringBuilder();
                        words.put(script, sample);
                    }
                    if (sample.length() < SAMPLE_LENGTH) {
                        // A space between words, so they're told apart.
                        if (sample.length() > 0 && !Integer.valueOf(i).equals(wordEnds.get(script))) {
                            sample.append(' ');
                        }
                        sample.appendCodePoint(cp);
                    }
                    wordEnds.put(script, i + n);
                }
                i += n;
            }
            if (uncovered && all.length() < SAMPLE_LENGTH) {
                all.append(text).append(' ');
            }
        }
        Map<Integer, String> result = new HashMap<>();
        if (words.isEmpty()) {
            return result;
        }
        List<String> detected = detector.detect(all.toString());
        for (Map.Entry<Integer, StringBuilder> entry : words.entrySet()) {
            int script = entry.getKey();
            String lang = firstCovering(detected, script);
            if (lang == null) {
                lang = firstCovering(detector.detect(entry.getValue().toString()), script);
            }
            if (lang == null) {
                lang = firstCovering(userLangs, script);
            }
            if (lang != null) {
                result.put(script, lang);
            }
        }
        return result;
    }

    private static String firstCovering(List<String> langs, int script) {
        for (String lang : langs) {
            if (covers(lang, script)) {
                return lang;
            }
        }
        return null;
    }

    // Brackets or slashes around a short stretch of text, which is a phonetic
    // transcription if it has a phonetic letter or mark in it.
    private static final Pattern DELIMITED = Pattern.compile("\\[[^\\[\\]\\n]{1,80}\\]|/[^/\\s][^/\\n]{0,79}/");
    // IPA Extensions, Spacing Modifier Letters (ˈ ˌ ː...), Phonetic Extensions,
    // and the IPA letters taken from other blocks.
    private static final Pattern PHONETIC = Pattern.compile("[\\u0250-\\u02ff\\u1d00-\\u1dbfæðŋθ]");

    static boolean[] transcriptions(String text) {
        boolean[] skip = new boolean[text.length()];
        Matcher m = DELIMITED.matcher(text);
        while (m.find()) {
            if (PHONETIC.matcher(m.group()).find()) {
                for (int i = m.start(); i < m.end(); i++) {
                    skip[i] = true;
                }
            }
        }
        return skip;
    }

    // Splits text into the parts to speak, each in one language: lang for
    // scripts it's written in, else the language scriptLangs has for the
    // script, else lang. Between two languages, spaces, punctuation and digits
    // up to the first space go with the language before, the rest with the
    // language after. Transcriptions and parts with nothing to say are left
    // out.
    static List<Segment> segments(String text, String lang, Map<Integer, String> scriptLangs) {
        List<Segment> segments = new ArrayList<>();
        boolean[] skip = transcriptions(text);
        int start = -1;
        String segmentLang = null;
        int letterEnd = -1;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int n = Character.charCount(cp);
            if (skip[i]) {
                if (start >= 0) {
                    add(segments, text, start, i, segmentLang == null ? lang : segmentLang);
                    start = -1;
                    segmentLang = null;
                }
                i += n;
                continue;
            }
            if (start < 0) {
                start = i;
            }
            int script = letterScript(cp);
            if (script >= 0) {
                if (segmentLang == null) {
                    segmentLang = langFor(script, lang, scriptLangs);
                } else if (!covers(segmentLang, script)) {
                    String next = langFor(script, lang, scriptLangs);
                    if (!next.equals(segmentLang)) {
                        int cut = i;
                        for (int k = letterEnd; k < i; k++) {
                            if (Character.isWhitespace(text.charAt(k))) {
                                cut = k + 1;
                                break;
                            }
                        }
                        add(segments, text, start, cut, segmentLang);
                        start = cut;
                        segmentLang = next;
                    }
                }
                letterEnd = i + n;
            }
            i += n;
        }
        if (start >= 0) {
            add(segments, text, start, text.length(), segmentLang == null ? lang : segmentLang);
        }
        return segments;
    }

    private static String langFor(int script, String lang, Map<Integer, String> scriptLangs) {
        if (covers(lang, script)) {
            return lang;
        }
        String scriptLang = scriptLangs.get(script);
        return scriptLang == null ? lang : scriptLang;
    }

    private static void add(List<Segment> segments, String text, int start, int end, String lang) {
        for (int i = start; i < end; i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) {
                segments.add(new Segment(start, end, lang));
                return;
            }
        }
    }
}
