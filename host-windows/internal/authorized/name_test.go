package authorized

import (
	"strings"
	"testing"
	"unicode"
)

// SPEC-011 AC-11: a name keeps nothing that could act on the terminal or hide in it.
func TestCleanName(t *testing.T) {
	for name, want := range map[string]string{
		"Celular pessoal":                   "Celular pessoal",
		"Ação 📱 №1":                         "Ação 📱 №1",
		"Tab\tlet\r\n":                      "Tablet",
		"\x1b[2J\x1b]0;x\x07Fone\x7f":       "[2J]0;xFone",
		"\u009b31mVermelho":                 "31mVermelho",
		"\u202egnp.exe\u202c\u2066a\u2069":  "gnp.exea",
		"Zero\u200bWidth\u200d\u200e\ufeff": "ZeroWidth",
		"duas\u2028linhas\u2029":            "duaslinhas",
		"\u3164\u115f\u034f\ufe0f\u180b":    "",
		"\u2800 \u2800":                     "",
		"\u2801 braille \u28ff":             "\u2801 braille \u28ff",
		"tag\U000e0041\U000e007f":           "tag",
		"soft\u00adhyphen\ufffe":            "softhyphen",
		"\x00 \u00a0\u3000 ":                "",
		"  nas bordas  ":                    "nas bordas",
		"":                                  "",
	} {
		if got := CleanName(name); got != want {
			t.Errorf("CleanName(%q) = %q, want %q", name, got, want)
		}
	}
}

// SPEC-011 AC-11: no code point of those classes survives, whatever surrounds it.
func TestCleanNameOfEveryCodePoint(t *testing.T) {
	for r := rune(0); r <= unicode.MaxRune; r++ {
		for _, got := range CleanName("a" + string(r) + "b") {
			if unicode.In(got, unicode.Cc, unicode.Cf, unicode.Zl, unicode.Zp) ||
				unicode.In(got, unicode.Other_Default_Ignorable_Code_Point, unicode.Variation_Selector) {
				t.Fatalf("U+%04X left U+%04X in the name", r, got)
			}
		}
	}
	if long := strings.Repeat("é", 32); CleanName(long) != long {
		t.Fatal("a name of 64 bytes must stay whole")
	}
}
