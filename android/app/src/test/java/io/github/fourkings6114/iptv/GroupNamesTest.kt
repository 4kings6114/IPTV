package io.github.fourkings6114.iptv

import io.github.fourkings6114.iptv.data.AppLanguage
import io.github.fourkings6114.iptv.data.GroupNames
import org.junit.Assert.*
import org.junit.Test

class GroupNamesTest {
    @Test fun everyBuiltInCatalogGroupHasBothLocalizedLabels() {
        val builtIns = listOf(
            "فارسی - تلویزیون" to "Persian - TV",
            "فارسی - استانی و محلی" to "Persian - Provincial & Local",
            "فارسی - فیلم و سریال" to "Persian - Movies & Series",
            "فارسی - موزیک" to "Persian - Music",
            "اخبار - فارسی" to "News - Persian",
            "اخبار انگلیسی و سایر زبان‌ها" to "News - English & Other Languages",
            "ورزشی" to "Sports",
            "esport -poker" to "esport -poker",
            "موزیک انگلیسی و سایر" to "Music - English & Other",
            "موزیک راک و کلاسیک" to "Music - Rock & Classic",
            "فیلم وسریال انگلیسی-سایر" to "Movies & Series - English & Other",
            "فیلم اکشن" to "Movies - Action",
            "فیلم ترسناک" to "Movies - Horror",
            "سرگرمی انگلیسی و سایر" to "Entertainment - English & Other",
            "کارتون انگلیسی و سایر" to "Cartoons - English & Other",
            "مستند وعلمی انگلیسی-سایر زبان ها" to "Documentary & Science - English & Other Languages",
            "سبک زندگی، آشپزی و سفر" to "Lifestyle, Cooking & Travel",
            "حیوانات و طبیعت" to "Animals & Nature",
            "سایر" to "Other",
            "فیلم هندی و بالیوود" to "Indian Movies & Bollywood",
            "فیلم هندی" to "Indian Movies",
            "موزیک هندی" to "Indian Music",
        )
        for ((key, english) in builtIns) {
            assertEquals("canonical key must be stable: $key", key, GroupNames.canonical(key))
            assertEquals("English UI label for $key", english, GroupNames.display(key, AppLanguage.EN))
            assertTrue("Persian UI label for $key", GroupNames.display(key, AppLanguage.FA).any { it in '\u0600'..'\u06FF' })
        }
    }

    @Test fun oldMovieGroupsShareOneCanonicalKey() {
        for (old in listOf("فیلم انگلیسی و سایر", "کلاسیک (فیلم و سریال قدیمی)", "سریال و کمدی", "Movies - Classic", "Series & Comedy")) {
            assertEquals(GroupNames.MOVIES, GroupNames.canonical(old))
            assertEquals("Movies & Series - English & Other", GroupNames.display(old, AppLanguage.EN))
            assertEquals(GroupNames.MOVIES, GroupNames.display(old, AppLanguage.FA))
        }
        assertEquals(1, GroupNames.canonicalSet(setOf("سریال و کمدی", "فیلم انگلیسی و سایر")).size)
        assertEquals("فیلم اکشن", GroupNames.canonical("فیلم اکشن"))
        assertEquals("فیلم ترسناک", GroupNames.canonical("فیلم ترسناک"))
        assertEquals("فارسی - فیلم و سریال", GroupNames.canonical("فارسی - فیلم و سریال"))
    }

    @Test fun historicalBuiltInAliasesAreTranslatedAndCanonicalized() {
        val aliases = mapOf(
            "اخبار - انگلیسی" to "اخبار انگلیسی و سایر زبان‌ها",
            "اخبار - سایر زبان‌ها" to "اخبار انگلیسی و سایر زبان‌ها",
            "موزیک - انگلیسی‌زبان" to "موزیک انگلیسی و سایر",
            "موزیک - اروپا" to "موزیک انگلیسی و سایر",
            "موزیک - راک" to "موزیک راک و کلاسیک",
            "موزیک - MTV" to "موزیک راک و کلاسیک",
            "فیلم - انگلیسی‌زبان" to GroupNames.MOVIES,
            "فیلم - خاورمیانه" to GroupNames.MOVIES,
            "سرگرمی - اروپا" to "سرگرمی انگلیسی و سایر",
            "کودک و کارتون - خاورمیانه" to "کارتون انگلیسی و سایر",
            "مستند و علمی - انگلیسی" to "مستند وعلمی انگلیسی-سایر زبان ها",
        )
        for ((old, canonical) in aliases) {
            assertEquals(old, canonical, GroupNames.canonical(old))
            assertTrue(GroupNames.display(old, AppLanguage.FA).any { it in '\u0600'..'\u06FF' })
            assertFalse(GroupNames.display(old, AppLanguage.EN).any { it in '\u0600'..'\u06FF' })
        }
    }

    @Test fun gamingAndUnknownCustomGroupsKeepTheirIdentity() {
        assertEquals(GroupNames.ESPORT, GroupNames.canonical("گیمینگ، ورزش‌های الکترونیک و پوکر"))
        assertEquals("esport -poker", GroupNames.display(GroupNames.ESPORT, AppLanguage.EN))
        assertEquals("ورزش‌های الکترونیک-پوکر", GroupNames.display(GroupNames.ESPORT, AppLanguage.FA))
        for (group in listOf("Music - Rock & Classic", "News - Persian", "Movies - Action", "Other")) {
            val key = GroupNames.canonical(group)
            assertEquals(key, GroupNames.canonical(GroupNames.display(key, AppLanguage.EN)))
            assertEquals(key, GroupNames.canonical(GroupNames.display(key, AppLanguage.FA)))
        }
        assertEquals("My Private Group", GroupNames.display("My Private Group", AppLanguage.FA))
    }
}
