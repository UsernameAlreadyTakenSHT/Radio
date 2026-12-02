package io.github.usernamealreadytakensht.radio

/**
 * The upper half (0x80–0xFF) of the EBU Latin based repertoire, the character set of RDS names
 * and texts and of DAB labels (ETSI TS 101 756 table 1); the lower half is taken as ASCII.
 */
private const val EBU_80 =
    "áàéèíìóòúùÑÇŞß¡Ĳâäêëîïôöûüñçşğıĳ" +
        "ªα©‰Ğěňőπ€£$←↑→↓º¹²³±İńűµ¿÷°¼½¾§" +
        "ÁÀÉÈÍÌÓÒÚÙŘČŠŽÐĿÂÄÊËÎÏÔÖÛÜřčšžđŀ" +
        "ÃÅÆŒŷÝÕØÞŊŔĆŚŹŦðãåæœŵýõøþŋŕćśźŧ "

/** The character of an EBU Latin code; control codes come out as spaces. */
fun ebuLatinChar(code: Int): Char = when (code) {
    in 0x20..0x7E -> code.toChar()
    in 0x80..0xFF -> EBU_80[code - 0x80]
    else -> ' '
}
