package io.github.venompool888.capsulesms;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class AppLanguageTest {
    @Test
    public void fromLanguageTagMapsSystemEnglishChineseAndRussian() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag(null));
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag(""));
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromLanguageTag("   "));

        assertEquals(AppLanguage.ZH, AppLanguage.fromLanguageTag("zh"));
        assertEquals(AppLanguage.ZH, AppLanguage.fromLanguageTag("zh-CN"));
        assertEquals(AppLanguage.ZH, AppLanguage.fromLanguageTag("zh-Hans-CN"));
        assertEquals(AppLanguage.ZH, AppLanguage.fromLanguageTag(" ZH-tw "));

        assertEquals(AppLanguage.RU, AppLanguage.fromLanguageTag("ru"));
        assertEquals(AppLanguage.RU, AppLanguage.fromLanguageTag("ru-RU"));
        assertEquals(AppLanguage.RU, AppLanguage.fromLanguageTag(" RU "));

        assertEquals(AppLanguage.EN, AppLanguage.fromLanguageTag("en"));
        assertEquals(AppLanguage.EN, AppLanguage.fromLanguageTag("en-AU"));
        assertEquals(AppLanguage.EN, AppLanguage.fromLanguageTag("fr-FR"));
    }

    @Test
    public void enumValuesExposeExpectedLanguageTagsAndLabels() {
        assertNull(AppLanguage.SYSTEM.languageTag);
        assertEquals("en", AppLanguage.EN.languageTag);
        assertEquals("zh-CN", AppLanguage.ZH.languageTag);
        assertEquals("ru", AppLanguage.RU.languageTag);

        for (AppLanguage language : AppLanguage.values()) {
            assertTrue("Expected valid string resource id for " + language, language.labelRes != 0);
        }
    }

    @Test
    public void resolveChannelLocaleTagPrefersExplicitOverrideAndFallsBackToSystem() {
        assertEquals("zh-CN", AppLanguage.resolveChannelLocaleTag(AppLanguage.ZH, "en-US"));
        assertEquals("ru", AppLanguage.resolveChannelLocaleTag(AppLanguage.RU, "zh-CN"));
        assertEquals("en", AppLanguage.resolveChannelLocaleTag(AppLanguage.EN, "ru-RU"));
        assertEquals("zh-CN", AppLanguage.resolveChannelLocaleTag(AppLanguage.SYSTEM, " zh-CN "));
        assertNull(AppLanguage.resolveChannelLocaleTag(AppLanguage.SYSTEM, "   "));
        assertNull(AppLanguage.resolveChannelLocaleTag(AppLanguage.SYSTEM, null));
    }
}
