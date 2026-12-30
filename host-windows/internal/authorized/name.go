package authorized

import (
	"strings"
	"unicode"
)

// CleanName removes from the name a phone gave every control and invisible character, including those that change the
// direction of the text, so that a name cannot move the cursor, hide or rewrite anything on the terminal. The result is
// empty when nothing that shows is left.
func CleanName(name string) string {
	cleaned := strings.Map(func(r rune) rune {
		// Graphic leaves out control and format characters, line and paragraph separators, private use and code points
		// that are not assigned; the two other classes are letters and marks that draw nothing, and so does the
		// symbol for braille without dots.
		invisible := r == '\u2800' ||
			unicode.In(r, unicode.Other_Default_Ignorable_Code_Point, unicode.Variation_Selector)
		if !unicode.IsGraphic(r) || invisible {
			return -1
		}
		return r
	}, name)
	return strings.TrimSpace(cleaned)
}
