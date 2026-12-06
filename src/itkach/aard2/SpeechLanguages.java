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

// Which language to speak each part of a text in. Text with a lang attribute
// is spoken in that language. Text without one often mixes languages - a
// bilingual dictionary entry is English and Russian words in turn - and a
// text-to-speech engine given such text reads it all in one voice. What can be
// told apart reliably is the writing system, so such text is split where the
// script changes, and each script gets a language detected for the page.
// Languages that share a script can't be told apart this way. Phonetic
// transcriptions are left out: the voice says the word anyway. Scripts come
// from the platform's ICU (android.icu, API 24+; the app's own ICU4J is
// stripped of the data for this); before that, text without a lang is spoken
// in the engine's default voice.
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

    // A language for each script in texts without a lang: the first one
    // written in the script among those detected for these texts, else among
    // those detected for that script's words alone, else among userLangs.
    // Scripts with none are left out.
    static Map<Integer, String> resolve(List<String> texts, List<String> langs,
                                        Detector detector, List<String> userLangs) {
        StringBuilder all = new StringBuilder();
        Map<Integer, StringBuilder> words = new LinkedHashMap<>();
        // Where the last letter of each script in the current text ends.
        Map<Integer, Integer> wordEnds = new HashMap<>();
        for (int t = 0; t < texts.size(); t++) {
            if (!langs.get(t).isEmpty()) {
                continue;
            }
            String text = texts.get(t);
            boolean hasLetters = false;
            wordEnds.clear();
            for (int i = 0; i < text.length(); ) {
                int cp = text.codePointAt(i);
                int n = Character.charCount(cp);
                int script = letterScript(cp);
                if (script >= 0) {
                    hasLetters = true;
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
            if (hasLetters && all.length() < SAMPLE_LENGTH) {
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

    // Splits text into the parts to speak, each in one language. Text with a
    // lang is all in it. Text without one is split where the script changes,
    // each part in the language scriptLangs has for its script, if any. It
    // takes a word to change the language: a letter on its own or a Roman
    // numeral is a symbol to the voice already speaking, like a digit. Between
    // two languages, spaces, punctuation and digits up to the first space go
    // with the language before, the rest with the language after.
    // Transcriptions and parts with nothing to say are left out.
    static List<Segment> segments(String text, String lang, Map<Integer, String> scriptLangs) {
        List<Segment> segments = new ArrayList<>();
        boolean[] skip = transcriptions(text);
        // The segment being built: where it starts (-1 when there's none), its
        // language once a word has set it, the language of its first letter
        // for when it has no words, and where its last word ends.
        int start = -1;
        String segmentLang = null;
        String firstLetterLang = null;
        int wordEnd = -1;
        for (int i = 0; i < text.length(); ) {
            if (skip[i]) {
                if (start >= 0) {
                    add(segments, text, start, i, segmentLang, firstLetterLang, lang);
                    start = -1;
                    segmentLang = null;
                    firstLetterLang = null;
                    wordEnd = -1;
                }
                i++;
                continue;
            }
            if (start < 0) {
                start = i;
            }
            int cp = text.codePointAt(i);
            int script = lang.isEmpty() ? letterScript(cp) : -1;
            if (script < 0) {
                i += Character.charCount(cp);
                continue;
            }
            int end = wordEnd(text, i, script);
            String wordLang = scriptLangs.get(script);
            if (wordLang == null) {
                wordLang = "";
            }
            if (firstLetterLang == null) {
                firstLetterLang = wordLang;
            }
            if (isWord(text, i, end)) {
                if (segmentLang == null) {
                    segmentLang = wordLang;
                } else if (!covers(segmentLang, script) && !wordLang.equals(segmentLang)) {
                    int cut = cut(text, wordEnd, i);
                    add(segments, text, start, cut, segmentLang, firstLetterLang, lang);
                    start = cut;
                    segmentLang = wordLang;
                    firstLetterLang = wordLang;
                }
                wordEnd = end;
            }
            i = end;
        }
        if (start >= 0) {
            add(segments, text, start, text.length(), segmentLang, firstLetterLang, lang);
        }
        return segments;
    }

    // The end of the word at start: letters of script, and the marks on them.
    private static int wordEnd(String text, int start, int script) {
        int i = start;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            int type = Character.getType(cp);
            boolean mark = type == Character.NON_SPACING_MARK
                    || type == Character.COMBINING_SPACING_MARK || type == Character.ENCLOSING_MARK;
            if (!mark && letterScript(cp) != script) {
                break;
            }
            i += Character.charCount(cp);
        }
        return i;
    }

    private static final Pattern ROMAN_NUMERAL =
            Pattern.compile("M{0,3}(CM|CD|D?C{0,3})(XC|XL|L?X{0,3})(IX|IV|V?I{0,3})");

    private static boolean isWord(String text, int start, int end) {
        String word = text.substring(start, end);
        return word.codePointCount(0, word.length()) > 1 && !ROMAN_NUMERAL.matcher(word).matches();
    }

    // Where the text between a word in one language (ending at from) and a word
    // in the next (starting at to) is cut between them.
    private static int cut(String text, int from, int to) {
        for (int k = from; k < to; k++) {
            if (Character.isWhitespace(text.charAt(k))) {
                return k + 1;
            }
        }
        return to;
    }

    private static void add(List<Segment> segments, String text, int start, int end,
                            String segmentLang, String firstLetterLang, String lang) {
        for (int i = start; i < end; i++) {
            if (Character.isLetterOrDigit(text.charAt(i))) {
                segments.add(new Segment(start, end, segmentLang != null ? segmentLang
                        : firstLetterLang != null ? firstLetterLang : lang));
                return;
            }
        }
    }
}
