package identify

import (
	"regexp"
	"strings"
)

// NormalizeISBN turns any written form (hyphens, ISBN-10) into a checked ISBN-13, so one book has one number.
func NormalizeISBN(s string) (string, bool) {
	s = strings.ToUpper(strings.NewReplacer("-", "", " ", "").Replace(s))
	switch len(s) {
	case 10:
		sum := 0
		for i, r := range s {
			d := int(r - '0')
			if r == 'X' && i == 9 {
				d = 10
			} else if d < 0 || d > 9 {
				return "", false
			}
			sum += d * (10 - i)
		}
		if sum%11 != 0 {
			return "", false
		}
		s = "978" + s[:9]
		return s + check13(s), true
	case 13:
		if strings.Trim(s, "0123456789") != "" || (s[:3] != "978" && s[:3] != "979") || check13(s[:12]) != s[12:] {
			return "", false
		}
		return s, true
	}
	return "", false
}

// check13 is the last digit for the first twelve.
func check13(s string) string {
	sum := 0
	for i, r := range s {
		sum += int(r-'0') * (1 + 2*(i%2))
	}
	return string(rune('0' + (10-sum%10)%10))
}

var isbnLike = regexp.MustCompile(`\d[\d -]{8,}[\dXx]`)

// printedISBN finds the number in the text next to a barcode. Ten digits could be a phone number, so those need the word.
func printedISBN(blocks []Block) (string, bool) {
	for _, b := range blocks {
		named := strings.Contains(strings.ToUpper(b.Text), "ISBN")
		for _, s := range isbnLike.FindAllString(b.Text, -1) {
			if n, ok := NormalizeISBN(s); ok && (named || len(strings.NewReplacer("-", "", " ", "").Replace(s)) == 13) {
				return n, true
			}
		}
	}
	return "", false
}
