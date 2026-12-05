package com.cobblepalsworld.tag

import net.minecraft.Bootstrap
import net.minecraft.SharedConstants
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test

/**
 * Moved from :common, where it failed: tag types resolve items, which needs a bootstrapped game.
 * fabric-loader-junit runs it under Knot.
 */
class TagTypeDefinitionsTest {
    companion object {
        @JvmStatic
        @BeforeAll
        fun bootstrap() {
            SharedConstants.createGameVersion()
            Bootstrap.initialize()
        }
    }

    @Test
    fun `every tag type resolves a definition with a matching id`() {
        for (type in TagType.entries) {
            val definition = TagTypeDefinitions.get(type)
            assertEquals(type.id, definition.id, "definition id must match the role's persistent id")
        }
    }

    @Test
    fun `fromId round trips every persistent id`() {
        for (type in TagType.entries) {
            assertEquals(type, TagType.fromId(type.id))
        }
        assertNull(TagType.fromId("not_a_role"))
    }

    @Test
    fun `binding support is derived from the binding mode`() {
        for (type in TagType.entries) {
            assertEquals(type.bindingMode != BindingMode.NONE, type.supportsBinding)
        }
    }
}
