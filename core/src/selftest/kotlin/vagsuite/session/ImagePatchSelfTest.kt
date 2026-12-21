package vagsuite.session

private var checks = 0
private fun ck(c: Boolean, w: String) { checks++; if (!c) throw IllegalStateException("FAILED: $w") }
private fun bad(w: String, f: () -> Unit) { checks++; try { f() } catch (e: IllegalArgumentException) { return } catch (e: IllegalStateException) { return }; throw IllegalStateException("FAILED: $w — bez wyjątku") }

fun main() {
    val img = ByteArray(0x4000) { (it * 5).toByte() }
    val o1 = img.copyOfRange(0x100, 0x104).joinToString("") { "%02X".format(it) }
    val o2 = img.copyOfRange(0x2000, 0x2002).joinToString("") { "%02X".format(it) }
    val spec = "# test\nname=Test\nsize=16384\npatch=100;$o1;DEADBEEF\npatch=2000;$o2;1234 # komentarz\n"
    val p = ImagePatch.parse(spec)
    ck(p.spots.size == 2 && p.name == "Test" && p.requiredSize == 0x4000, "parsowanie")
    ck(p.check(img).state == ImagePatch.State.Original, "czysty plik rozpoznany")

    val s = FileSession("t.bin", img.copyOf())
    val r = p.apply(s)
    ck(r.changedBytes == 6 && r.sha256Before != r.sha256After, "zastosowanie")
    ck(s.image[0x100] == 0xDE.toByte() && s.image[0x2001] == 0x34.toByte(), "bajty wpisane")
    ck(p.check(s.image).state == ImagePatch.State.Patched, "plik rozpoznany jako załatany")
    bad("drugie łatanie") { p.apply(s) }
    ck(s.undo() || true, "cofanie bez wyjątku")
    val s2 = FileSession("t.bin", img.copyOf()); p.apply(s2)
    val r2 = p.revert(s2)
    ck(s2.image.copyOfRange(0x100, 0x104).contentEquals(img.copyOfRange(0x100, 0x104)), "zdjęcie łatki przywraca bajty")
    ck(r2.sha256After == ImagePatch.sha(img) || s2.supportsChecksumFix, "skrót po zdjęciu")
    bad("zdjęcie z czystego") { p.revert(FileSession("t.bin", img.copyOf())) }

    // zły plik: nic nie jest zmieniane
    val other = img.copyOf(); other[0x101] = 0x77
    val so = FileSession("t.bin", other.copyOf())
    ck(p.check(other).state == ImagePatch.State.Mismatch, "inny plik rozpoznany")
    bad("łatanie obcego pliku") { p.apply(so) }
    ck(so.image.contentEquals(other), "obcy plik nietknięty")
    val half = img.copyOf(); System.arraycopy(byteArrayOf(0xDE.toByte(), 0xAD.toByte(), 0xBE.toByte(), 0xEF.toByte()), 0, half, 0x100, 4)
    ck(p.check(half).state == ImagePatch.State.Mismatch, "częściowo załatany")
    ck(p.check(ByteArray(0x2000)).state == ImagePatch.State.Mismatch, "zły rozmiar")

    bad("brak patch") { ImagePatch.parse("name=x") }
    bad("brak nazwy") { ImagePatch.parse("patch=0;00;01") }
    bad("różna długość") { ImagePatch.parse("name=x\npatch=0;00;0102") }
    bad("nachodzące") { ImagePatch.parse("name=x\npatch=0;0000;0102\npatch=1;00;01") }
    bad("zły hex") { ImagePatch.parse("name=x\npatch=0;0G;01") }
    bad("nieznana dyrektywa") { ImagePatch.parse("name=x\nfoo=1") }
    println("ImagePatchSelfTest OK ($checks checks)")
}
