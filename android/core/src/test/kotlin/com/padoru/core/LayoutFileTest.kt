package com.padoru.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LayoutFileTest {
    private val jump = Macro("aaaa", "Jump", listOf(Block.Hold(Action.Press(Button.A), 50), Block.Wait(20)))
    private val turn = Macro("bbbb", "Turn", listOf(Block.Hold(Action.Stick(left = true), 100, listOf(Point(0, 0.123f, -1f), Point(50, 1f, 0f, glides = true)))))
    private val layout = Presets.of(Preset.SHOOTER).copy(
        id = "abcd", name = "Mine",
        starts = listOf(Start(setOf(Action.Press(Button.A), Action.Press(Button.B)), "aaaa", Run.ONCE), Start(setOf(Action.Press(Button.X), Action.Press(Button.Y)), "bbbb", Run.ONCE)),
    )

    private fun read(text: String) = LayoutFile.read(text.toByteArray())
    private fun write(layout: Profile = this.layout, macros: List<Macro> = listOf(jump, turn)) = LayoutFile.write(layout, macros.associateBy { it.id })
    private fun changed(change: (JSONObject) -> Unit) = read(JSONObject(write()).also(change).toString())

    @Test fun `it's the same after export and import`() {
        assertEquals(LayoutFile.Content(layout, listOf(jump, turn)), read(write()))
        for (preset in Preset.entries) assertEquals(LayoutFile.Content(Presets.of(preset), emptyList<Macro>()), read(write(Presets.of(preset))))
    }

    @Test fun `every setting of a style comes back`() {
        val photo = byteArrayOf(1, 2, 3)
        val wall = ByteArray(5000) { it.toByte() }
        val letters = byteArrayOf(9, 8)
        val files = listOf(photo, wall, letters).associateBy(Picture::idOf)
        val small = Picture(Picture.idOf(photo), Fit.STRETCH, zoom = Picture.ZOOMS.start, x = -1f, y = 0.25f, rest = 0xFF1E88E5.toInt())
        val behind = Picture(Picture.idOf(wall), Fit.FIT, zoom = 2.5f, x = 1f, rest = Look.WHITE)
        val half = Tone.entries.associateWith { Look.OPACITIES.first + it.ordinal }
        val looks = Design.entries.map { Look(design = it) } + Letters.entries.map { Look(letters = it, text = "Go!") } +
            listOf(Look.NONE, Look.BLACK, Look.WHITE, Look.XBOX, Look.PLAYSTATION, Look.NINTENDO, 0xFF123456.toInt()).map { Look(fill = it, outline = it, letterColor = it) } +
            Look(fill = Look.PICTURE, picture = small, fillSeen = half, outlineSeen = half, letterSeen = half) + Look(picture = small.copy(rest = null))
        val places = Corners.entries.map { Place(Anchor.LEFT, 20f, 30f, 12f, 8f, round = false, corners = it) } + Place(Anchor.LEFT, 20f, 30f, 12f, 8f)
        for (style in LightsStyle.entries) for (own in looks) {
            val items = layout.items.mapIndexed { at, item -> item.copy(look = looks[(at + looks.indexOf(own)) % looks.size], place = places[at % places.size]) }
            val all = layout.copy(
                items = items, lightsStyle = style, showsPlayer = own.design == null,
                look = own.copy(font = Font("My font", Picture.idOf(letters)), letterSize = 80, design = own.design ?: Design.SOLID, letters = own.letters ?: Letters.NINTENDO, ground = Look.PICTURE, groundPicture = behind, groundSeen = half),
            )
            val back = read(LayoutFile.write(all, listOf(jump, turn).associateBy { it.id }, mapOf("Dark" to byteArrayOf(1, 2), "Light" to byteArrayOf(3)), files::get, files::get)) as LayoutFile.Content
            assertEquals(all, back.layout)
            assertEquals(all.pictures.toSet(), back.pictures.keys)
            assertTrue(back.fonts.getValue(Picture.idOf(letters)).contentEquals(letters))
            for ((id, file) in back.pictures) assertTrue(file.contentEquals(files.getValue(id)))
        }
    }

    @Test fun `only the macros that it starts are in it`() {
        val other = jump.copy(id = "cccc", name = "Private")
        assertTrue("Private" !in write(macros = listOf(jump, turn, other)))
        assertEquals("one that was deleted", LayoutFile.Content(layout.copy(starts = layout.starts.take(1)), listOf(jump)), read(write(macros = listOf(jump))))
    }

    @Test fun `what isn't one of ours`() {
        for (text in listOf("", "   ", "hello", "[]", "{}", "null", "{\"version\":1}", ProfileFile.write(layout), write().dropLast(5), write().drop(1), "\u0000\u0001PK"))
            assertEquals(text.take(20), LayoutFile.Problem.UNKNOWN, read(text))
        assertEquals(LayoutFile.Problem.UNKNOWN, LayoutFile.read(ByteArray(1000) { (it * 7).toByte() }))
        assertEquals(LayoutFile.Problem.UNKNOWN, changed { it.put("kind", "something else") })
        assertEquals(LayoutFile.Problem.UNKNOWN, changed { it.getJSONObject("layout").put("id", "../../shared_prefs") })
        assertEquals(LayoutFile.Problem.UNKNOWN, changed { it.getJSONObject("layout").getJSONArray("items").getJSONObject(0).put("x", 1e30) })
        assertEquals("a damaged macro", LayoutFile.Problem.UNKNOWN, changed { it.getJSONArray("macros").getJSONObject(0).put("blocks", 5) })
    }

    @Test fun `made to break the app`() {
        for (deep in listOf("[", "{\"a\":", "[[],", "{\"layout\":["))
            assertEquals(LayoutFile.Problem.UNKNOWN, read(deep.repeat(200_000)))
        assertEquals(LayoutFile.Problem.TOO_LARGE, LayoutFile.read(ByteArray(LayoutFile.MOST_BYTES + 1)))
        assertEquals("more macros than there can be", LayoutFile.Problem.UNKNOWN, changed { file ->
            val one = file.getJSONArray("macros").getJSONObject(0)
            repeat(Macros.MOST) { file.getJSONArray("macros").put(JSONObject(one.toString()).put("id", "x$it")) }
        })
        assertEquals("the same one twice", LayoutFile.Problem.UNKNOWN, changed { it.getJSONArray("macros").put(it.getJSONArray("macros").getJSONObject(0)) })
    }

    @Test fun `from a later version`() {
        assertEquals(LayoutFile.Problem.NEWER, changed { it.put("version", 3) })
        assertEquals(LayoutFile.Problem.NEWER, changed { it.getJSONObject("layout").put("version", 3) })
        assertEquals(LayoutFile.Problem.NEWER, changed { it.getJSONArray("macros").getJSONObject(1).put("version", 2) })
        assertEquals("whatever else is in it", LayoutFile.Problem.NEWER, changed { it.put("version", 9).remove("layout") })
        assertEquals(LayoutFile.Problem.UNKNOWN, changed { it.put("version", 0) })
    }

    @Test fun `names are as short and plain as if they were typed`() {
        val read = changed {
            it.getJSONObject("layout").put("name", "  A\nlong\tname ".padEnd(5000, 'x'))
            it.getJSONArray("macros").getJSONObject(0).put("name", "\n\n")
        } as LayoutFile.Content
        assertEquals("A long name " + "x".repeat(Profiles.LONGEST - 12), read.layout.name)
        assertEquals("Macro", read.macros[0].name)
    }

    @Test fun `what starts a macro that isn't in the file does nothing`() {
        val read = changed { it.getJSONArray("macros").remove(0) } as LayoutFile.Content
        assertEquals("it could be another one here", listOf("bbbb"), read.layout.starts.map { it.macro })
    }

    @Test fun `the name of the file`() {
        assertEquals("Mine.padoru", LayoutFile.nameOf(layout))
        assertEquals("a_b_c_d.padoru", LayoutFile.nameOf(layout.copy(name = "a/b\\c:d")))
        assertEquals("Layout.padoru", LayoutFile.nameOf(layout.copy(name = "..")))
        assertEquals("ÄÖ 日本.padoru", LayoutFile.nameOf(layout.copy(name = "ÄÖ 日本")))
    }

    @Test fun `never makes one that it can't read`() {
        val most = "a".repeat(LayoutFile.MOST_BYTES)
        assertEquals(LayoutFile.MOST_BYTES, LayoutFile.bytesOf(most).size)
        assertThrows(LayoutFile.TooLarge::class.java) { LayoutFile.bytesOf("ä" + most.drop(1)) }
    }

    /** Versions that are out can't be changed any more, so they have to recognise whatever comes later, such as pictures. */
    @Test fun `a later version can be larger or not even JSON`() {
        val start = "{\"kind\":\"Padoru layout\",\"version\":"
        assertEquals("every file starts like this", true, LayoutFile.write(Presets.of(Preset.STANDARD), emptyMap()).startsWith(start + "1,"))
        assertEquals("large", LayoutFile.Problem.NEWER, LayoutFile.read((start + "3,").toByteArray() + ByteArray(LayoutFile.MOST_BYTES) { 65 }))
        assertEquals("with bytes behind it", LayoutFile.Problem.NEWER, LayoutFile.read((start + "12}").toByteArray() + ByteArray(1000) { (it * 7).toByte() }))
        assertEquals("large, but not later", LayoutFile.Problem.TOO_LARGE, LayoutFile.read((start + "1,").toByteArray() + ByteArray(LayoutFile.MOST_BYTES) { 65 }))
        assertEquals("no such number", LayoutFile.Problem.UNKNOWN, LayoutFile.read((start + "9".repeat(50) + "}").toByteArray()))
    }
}
