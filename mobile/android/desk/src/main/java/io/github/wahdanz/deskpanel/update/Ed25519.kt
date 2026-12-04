package io.github.wahdanz.deskpanel.update

import java.math.BigInteger
import java.security.MessageDigest

/**
 * Ed25519 signature check (RFC 8032, section 6 reference algorithm), the same one the Mac updater
 * uses in app/update_signing.py. Verify only: the phone never signs anything.
 */
object Ed25519 {
    private val P: BigInteger = BigInteger.TWO.pow(255) - BigInteger.valueOf(19)
    private val Q: BigInteger = BigInteger.TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")
    private val D: BigInteger = BigInteger.valueOf(-121665).multiply(inv(BigInteger.valueOf(121666))).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.TWO.modPow((P - BigInteger.ONE).divide(BigInteger.valueOf(4)), P)
    private val G: Array<BigInteger> = run {
        val gy = BigInteger.valueOf(4).multiply(inv(BigInteger.valueOf(5))).mod(P)
        val gx = recoverX(gy, 0)!!
        arrayOf(gx, gy, BigInteger.ONE, gx.multiply(gy).mod(P))
    }

    private fun inv(x: BigInteger) = x.modPow(P - BigInteger.TWO, P)

    private fun add(a: Array<BigInteger>, b: Array<BigInteger>): Array<BigInteger> {
        val aa = (a[1] - a[0]).multiply(b[1] - b[0]).mod(P)
        val bb = (a[1] + a[0]).multiply(b[1] + b[0]).mod(P)
        val c = BigInteger.TWO.multiply(a[3]).multiply(b[3]).multiply(D).mod(P)
        val d = BigInteger.TWO.multiply(a[2]).multiply(b[2]).mod(P)
        val e = bb - aa; val f = d - c; val g = d + c; val h = bb + aa
        return arrayOf(e.multiply(f), g.multiply(h), f.multiply(g), e.multiply(h))
    }

    private fun mul(s0: BigInteger, p0: Array<BigInteger>): Array<BigInteger> {
        var s = s0; var p = p0
        var q = arrayOf(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
        while (s.signum() > 0) {
            if (s.testBit(0)) q = add(q, p)
            p = add(p, p)
            s = s.shiftRight(1)
        }
        return q
    }

    private fun equal(a: Array<BigInteger>, b: Array<BigInteger>) =
        (a[0].multiply(b[2]) - b[0].multiply(a[2])).mod(P).signum() == 0 &&
            (a[1].multiply(b[2]) - b[1].multiply(a[2])).mod(P).signum() == 0

    private fun recoverX(y: BigInteger, sign: Int): BigInteger? {
        if (y >= P) return null
        val x2 = (y.multiply(y) - BigInteger.ONE).multiply(inv(D.multiply(y).multiply(y) + BigInteger.ONE)).mod(P)
        if (x2.signum() == 0) return if (sign != 0) null else BigInteger.ZERO
        var x = x2.modPow((P + BigInteger.valueOf(3)).divide(BigInteger.valueOf(8)), P)
        if ((x.multiply(x) - x2).mod(P).signum() != 0) x = x.multiply(SQRT_M1).mod(P)
        if ((x.multiply(x) - x2).mod(P).signum() != 0) return null
        if ((if (x.testBit(0)) 1 else 0) != sign) x = P - x
        return x
    }

    private fun littleEndian(b: ByteArray) = BigInteger(1, b.reversedArray())

    private fun decompress(s: ByteArray): Array<BigInteger>? {
        if (s.size != 32) return null
        var y = littleEndian(s)
        val sign = if (y.testBit(255)) 1 else 0
        y = y.clearBit(255)
        val x = recoverX(y, sign) ?: return null
        return arrayOf(x, y, BigInteger.ONE, x.multiply(y).mod(P))
    }

    private fun sha512ModQ(vararg parts: ByteArray): BigInteger {
        val md = MessageDigest.getInstance("SHA-512")
        for (p in parts) md.update(p)
        return littleEndian(md.digest()).mod(Q)
    }

    fun verify(publicKey: ByteArray, message: ByteArray, signature: ByteArray): Boolean {
        if (publicKey.size != 32 || signature.size != 64) return false
        val a = decompress(publicKey) ?: return false
        val rBytes = signature.copyOfRange(0, 32)
        val r = decompress(rBytes) ?: return false
        val s = littleEndian(signature.copyOfRange(32, 64))
        if (s >= Q) return false
        val h = sha512ModQ(rBytes, publicKey, message)
        return equal(mul(s, G), add(r, mul(h, a)))
    }
}
