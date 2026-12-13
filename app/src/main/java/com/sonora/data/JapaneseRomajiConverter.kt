package com.sonora.data

import com.atilika.kuromoji.ipadic.Tokenizer

internal object JapaneseRomajiConverter {
    private val tokenizer by lazy { Tokenizer() }
    private val kana = "アイウエオカキクケコガギグゲゴサシスセソザジズゼゾタチツテトダヂヅデドナニヌネノハヒフヘホバビブベボパピプペポマミムメモヤユヨラリルレロワヲンヴァィゥェォ"
        .toList().zip("a i u e o ka ki ku ke ko ga gi gu ge go sa shi su se so za ji zu ze zo ta chi tsu te to da ji zu de do na ni nu ne no ha hi fu he ho ba bi bu be bo pa pi pu pe po ma mi mu me mo ya yu yo ra ri ru re ro wa o n vu a i u e o".split(' ')).toMap()
    private fun romanize(text:String)=buildString {
        var double=false
        for(c in text) when(c) {
            'ッ' -> double=true
            'ー' -> lastOrNull()?.takeIf {it in "aeiou"}?.let {append(it)}
            'ャ','ュ','ョ' -> {
                if(lastOrNull()=='i') deleteCharAt(lastIndex)
                if(!endsWith("sh") && !endsWith("ch") && !endsWith("j")) append('y')
                append(when(c){'ャ'->'a';'ュ'->'u';else->'o'})
            }
            else -> {
                val part=kana[c] ?: c.toString()
                if(double) append(if(part.startsWith("ch")) 't' else part.first())
                append(part);double=false
            }
        }
    }
    fun convert(line:String):String {
        if(line.none {it in 'ぁ'..'ヿ' || it in '一'..'鿿'}) return line
        return tokenizer.tokenize(line).map { token ->
            val reading=token.pronunciation?.takeUnless {it=="*"} ?: token.surface.map {if(it in 'ぁ'..'ゖ') it+96 else it}.joinToString("")
            romanize(reading)
        }.filter(String::isNotBlank).joinToString(" ")
    }
}
