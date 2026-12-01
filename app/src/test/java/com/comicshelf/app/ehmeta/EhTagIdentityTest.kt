package com.comicshelf.app.ehmeta

import org.junit.Assert.*
import org.junit.Test

class EhTagIdentityTest {
    @Test fun equalNamesInDifferentNamespacesHaveDifferentVisibleLabels() {
        assertEquals("male:眼镜", ehTagLabel("male", "glasses", "眼镜"))
        assertEquals("female:眼镜", ehTagLabel("female", "glasses", "眼镜"))
        assertNotEquals(ehTagLabel("male", "glasses", "眼镜"), ehTagLabel("female", "glasses", "眼镜"))
        assertEquals("male:glasses", ehTagLabel("male", "glasses", "  "))
    }

    @Test fun selectedNamespaceRemainsInEffectWhileSearching() {
        val filter = tagPickerFilter("female", " glasses ")
        assertEquals(" WHERE ns=? AND (name LIKE ? OR IFNULL(name_zh,'') LIKE ?)", filter.where)
        assertEquals(listOf("female", "%glasses%", "%glasses%"), filter.args)
        assertEquals("male", tagPickerFilter("male", "眼镜").args.first())
    }

    @Test fun allNamespacesOnlyApplyTheTextSearch() {
        assertEquals(listOf("%glasses%", "%glasses%"), tagPickerFilter(null, "glasses").args)
        assertFalse(tagPickerFilter(null, "glasses").where.contains("ns=?"))
    }

    @Test fun browsingAnEmptySearchKeepsOnlyTheNamespace() {
        assertEquals(TagPickerFilter(" WHERE ns=?", listOf("male")), tagPickerFilter("male", "  "))
        assertEquals(TagPickerFilter("", emptyList()), tagPickerFilter(null, ""))
    }
}
