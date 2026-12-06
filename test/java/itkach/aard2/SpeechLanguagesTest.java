package itkach.aard2;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.icu.lang.UScript;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Robolectric for the platform's ICU, which SpeechLanguages uses.
@RunWith(RobolectricTestRunner.class)
@Config(application = android.app.Application.class, sdk = 35)
public class SpeechLanguagesTest {

    private static final Map<Integer, String> EN_RU = new HashMap<>();

    static {
        EN_RU.put(UScript.LATIN, "en");
        EN_RU.put(UScript.CYRILLIC, "ru");
    }

    // The segments as "text|lang".
    private static List<String> spoken(String text, String lang, Map<Integer, String> scriptLangs) {
        List<String> result = new ArrayList<>();
        for (SpeechLanguages.Segment s : SpeechLanguages.segments(text, lang, scriptLangs)) {
            result.add(text.substring(s.start, s.end) + "|" + s.lang);
        }
        return result;
    }

    @Test
    public void languagesCoverTheirScripts() {
        assertTrue(SpeechLanguages.covers("en", UScript.LATIN));
        assertTrue(SpeechLanguages.covers("en-US", UScript.LATIN));
        assertTrue(SpeechLanguages.covers("ru", UScript.CYRILLIC));
        assertTrue(SpeechLanguages.covers("uk", UScript.CYRILLIC));
        assertTrue(SpeechLanguages.covers("ja", UScript.HAN));
        assertTrue(SpeechLanguages.covers("ja", UScript.HIRAGANA));
        assertFalse(SpeechLanguages.covers("ru", UScript.LATIN));
        assertFalse(SpeechLanguages.covers("", UScript.LATIN));
    }

    @Test
    public void mixedTextIsSplitByScript() {
        assertEquals(Arrays.asList(
                        "a |en",
                        " _pref. |en",
                        "(из первоначального предлога |ru",
                        "on) |en",
                        "1: в предикативных; напр.: |ru",
                        "abed |en",
                        "в постели;|ru"),
                spoken("a [ə] _pref. (из первоначального предлога on) 1: в предикативных; напр.: abed в постели;",
                        "", EN_RU));
    }

    @Test
    public void textWithLangIsAllInIt() {
        Map<Integer, String> scriptLangs = new HashMap<>(EN_RU);
        scriptLangs.put(UScript.GREEK, "el");
        assertEquals(Collections.singletonList("Інтеграл (лат. integer — цілий).|uk"),
                spoken("Інтеграл (лат. integer — цілий).", "uk", scriptLangs));
        assertEquals(Collections.singletonList("неон (Ne) — 2,5 ppm, вода|ru"),
                spoken("неон (Ne) — 2,5 ppm, вода", "ru", scriptLangs));
    }

    @Test
    public void lettersAndRomanNumeralsDontChangeLanguage() {
        Map<Integer, String> scriptLangs = new HashMap<>(EN_RU);
        scriptLangs.put(UScript.GREEK, "el");
        assertEquals(Collections.singletonList("минералом маггемитом — γ-оксидом железа(III), Марс|ru"),
                spoken("минералом маггемитом — γ-оксидом железа(III), Марс", "", scriptLangs));
        assertEquals(Collections.singletonList("достигает −2,94m (при сближении)|ru"),
                spoken("достигает −2,94m (при сближении)", "", scriptLangs));
    }

    @Test
    public void textOfNoWordsIsInItsFirstLettersLanguage() {
        assertEquals(Collections.singletonList("a|en"), spoken("a", "", EN_RU));
    }

    @Test
    public void transcriptionsAreLeftOut() {
        assertEquals(Arrays.asList("Integral |en", " is a noun.|en"),
                spoken("Integral /ˈɪntɪɡrəl/ is a noun.", "en", EN_RU));
        assertEquals(Collections.singletonList("50 km/h and/or [1] more|en"),
                spoken("50 km/h and/or [1] more", "en", EN_RU));
        assertTrue(SpeechLanguages.segments("[ə]", "", EN_RU).isEmpty());
    }

    @Test
    public void scriptLanguagesComeFromDetectionThenUserLanguages() {
        List<String> texts = Collections.singletonList("abed в постели; alive живой; afoot пешком");
        List<String> langs = Collections.singletonList("");
        // The whole text reads as Russian; its Latin words alone as English.
        SpeechLanguages.Detector detector = text ->
                text.contains("постели") ? Collections.singletonList("ru")
                        : text.equals("abed alive afoot") ? Collections.singletonList("en")
                        : Collections.emptyList();
        assertEquals(EN_RU, SpeechLanguages.resolve(texts, langs, detector, Collections.emptyList()));

        Map<Integer, String> fromUser = SpeechLanguages.resolve(texts, langs,
                SpeechLanguages.NO_DETECTOR, Arrays.asList("uk-UA", "en-GB"));
        assertEquals("uk-UA", fromUser.get(UScript.CYRILLIC));
        assertEquals("en-GB", fromUser.get(UScript.LATIN));
    }

    @Test
    public void textWithLangNeedsNoDetection() {
        assertTrue(SpeechLanguages.resolve(Collections.singletonList("Інтеграл (лат. integer)"),
                Collections.singletonList("uk"), text -> {
                    throw new AssertionError("nothing to detect");
                }, Collections.emptyList()).isEmpty());
    }
}
