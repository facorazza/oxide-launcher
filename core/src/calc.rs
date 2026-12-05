//! Safe arithmetic evaluation for the calculator row.
//!
//! The query box accepts anything, so this parser is deliberately small and
//! total: it never panics, it rejects instead of guessing, and it understands
//! only the characters a phone number pad offers. Nothing here touches the
//! network or the filesystem.
//!
//! Grammar:
//!
//! ```text
//! expr  := term (('+' | '-') term)*
//! term  := unary (('*' | '/' | '%') unary)*
//! unary := ('+' | '-')* atom
//! atom  := number | '(' expr ')'
//! ```

/// Longest expression, in bytes, accepted. Longer input is not a calculation.
pub const MAX_EXPRESSION_LEN: usize = 128;

/// Deepest parenthesis nesting accepted. Guards the recursive parser's stack.
const MAX_DEPTH: u32 = 32;

/// Evaluate `input` and format the result for display.
///
/// Returns `None` when the text is not a complete arithmetic expression, has no
/// operator (so app names and bare numbers never produce a row), divides by
/// zero, or overflows. Division is ordinary floating point; `%` is the
/// remainder.
pub fn evaluate(input: &str) -> Option<String> {
    let expression = input.trim();
    if expression.is_empty() || expression.len() > MAX_EXPRESSION_LEN {
        return None;
    }
    if !expression
        .bytes()
        .any(|b| matches!(b, b'+' | b'-' | b'*' | b'/' | b'%' | b'(' | b')'))
    {
        return None;
    }

    let mut parser = Parser {
        bytes: expression.as_bytes(),
        pos: 0,
        depth: 0,
    };
    let value = parser.expr()?;
    parser.skip_whitespace();
    if parser.pos != parser.bytes.len() {
        return None;
    }
    if !value.is_finite() {
        return None;
    }
    Some(format_number(value))
}

struct Parser<'a> {
    bytes: &'a [u8],
    pos: usize,
    depth: u32,
}

impl Parser<'_> {
    fn expr(&mut self) -> Option<f64> {
        let mut value = self.term()?;
        loop {
            self.skip_whitespace();
            match self.peek() {
                Some(b'+') => {
                    self.pos += 1;
                    value += self.term()?;
                }
                Some(b'-') => {
                    self.pos += 1;
                    value -= self.term()?;
                }
                _ => return Some(value),
            }
        }
    }

    fn term(&mut self) -> Option<f64> {
        let mut value = self.unary()?;
        loop {
            self.skip_whitespace();
            match self.peek() {
                Some(b'*') => {
                    self.pos += 1;
                    value *= self.unary()?;
                }
                Some(b'/') => {
                    self.pos += 1;
                    value /= self.unary()?;
                }
                Some(b'%') => {
                    self.pos += 1;
                    value %= self.unary()?;
                }
                _ => return Some(value),
            }
        }
    }

    /// Leading signs are applied iteratively: a long `---…` run cannot recurse
    /// the stack away.
    fn unary(&mut self) -> Option<f64> {
        let mut negative = false;
        loop {
            self.skip_whitespace();
            match self.peek() {
                Some(b'+') => self.pos += 1,
                Some(b'-') => {
                    self.pos += 1;
                    negative = !negative;
                }
                _ => break,
            }
        }
        let value = self.atom()?;
        Some(if negative { -value } else { value })
    }

    fn atom(&mut self) -> Option<f64> {
        self.skip_whitespace();
        match self.peek()? {
            b'(' => {
                if self.depth >= MAX_DEPTH {
                    return None;
                }
                self.depth += 1;
                self.pos += 1;
                let value = self.expr()?;
                self.skip_whitespace();
                if self.peek() != Some(b')') {
                    return None;
                }
                self.pos += 1;
                self.depth -= 1;
                Some(value)
            }
            _ => self.number(),
        }
    }

    fn number(&mut self) -> Option<f64> {
        let start = self.pos;
        let mut seen_dot = false;
        while let Some(byte) = self.peek() {
            match byte {
                b'0'..=b'9' => self.pos += 1,
                b'.' if !seen_dot => {
                    seen_dot = true;
                    self.pos += 1;
                }
                _ => break,
            }
        }
        if self.pos == start {
            return None;
        }
        // The slice is ASCII by construction. Parsing can still fail on `.` and
        // can return `inf` on overflow; the caller rejects non-finite results.
        std::str::from_utf8(&self.bytes[start..self.pos])
            .ok()?
            .parse()
            .ok()
    }

    fn skip_whitespace(&mut self) {
        while matches!(self.peek(), Some(byte) if byte.is_ascii_whitespace()) {
            self.pos += 1;
        }
    }

    fn peek(&self) -> Option<u8> {
        self.bytes.get(self.pos).copied()
    }
}

/// Render a result without floating-point noise and without exponent notation
/// for the magnitudes a launcher realistically shows.
fn format_number(value: f64) -> String {
    if value == 0.0 {
        return "0".to_owned();
    }
    let magnitude = value.abs();
    if !(1e-9..1e15).contains(&magnitude) {
        return format!("{value:e}");
    }
    if value == value.trunc() {
        return (value as i64).to_string();
    }
    // 12 decimal places hides the 0.30000000000000004 class of noise while
    // keeping every digit a user would expect from a calculator.
    let mut text = format!("{value:.12}");
    while text.ends_with('0') {
        text.pop();
    }
    if text.ends_with('.') {
        text.pop();
    }
    text
}

#[cfg(test)]
mod tests {
    use super::*;
    use proptest::prelude::*;

    #[test]
    fn respects_precedence() {
        assert_eq!(evaluate("2 + 3 * 4").as_deref(), Some("14"));
        assert_eq!(evaluate("2 * 3 + 4").as_deref(), Some("10"));
        assert_eq!(evaluate("10 - 2 - 3").as_deref(), Some("5"));
        assert_eq!(evaluate("7 % 4").as_deref(), Some("3"));
    }

    #[test]
    fn handles_parentheses_and_signs() {
        assert_eq!(evaluate("(2 + 3) * 4").as_deref(), Some("20"));
        assert_eq!(evaluate("-(2 + 3)").as_deref(), Some("-5"));
        assert_eq!(evaluate("-5 + 2").as_deref(), Some("-3"));
        assert_eq!(evaluate("--5").as_deref(), Some("5"));
        assert_eq!(evaluate(" 2 + 2 ").as_deref(), Some("4"));
    }

    #[test]
    fn divides_in_floating_point() {
        assert_eq!(evaluate("10 / 4").as_deref(), Some("2.5"));
        assert_eq!(evaluate("1 / 3").as_deref(), Some("0.333333333333"));
    }

    #[test]
    fn hides_float_noise() {
        assert_eq!(evaluate("0.1 + 0.2").as_deref(), Some("0.3"));
        assert_eq!(evaluate("1.5 * 2").as_deref(), Some("3"));
    }

    #[test]
    fn rejects_non_arithmetic_input() {
        for input in ["", "   ", "notes", "C++", "42", "1 +", "+", "1 2", "1..2"] {
            assert_eq!(evaluate(input), None, "unexpected result for {input:?}");
        }
    }

    #[test]
    fn rejects_unbalanced_parentheses() {
        assert_eq!(evaluate("(1 + 2"), None);
        assert_eq!(evaluate("1 + 2)"), None);
        assert_eq!(evaluate("()"), None);
    }

    #[test]
    fn rejects_division_by_zero() {
        assert_eq!(evaluate("1 / 0"), None);
        assert_eq!(evaluate("0 / 0"), None);
    }

    #[test]
    fn rejects_absurdly_deep_nesting() {
        let nested = format!("{}1{}", "(".repeat(1000), ")".repeat(1000));
        assert_eq!(evaluate(&nested), None);
    }

    #[test]
    fn rejects_overlong_input() {
        let mut input = "1".to_owned();
        input.push_str(&" + 1".repeat(MAX_EXPRESSION_LEN));
        assert_eq!(evaluate(&input), None);
    }

    #[test]
    fn large_and_small_values_use_exponent_notation() {
        assert_eq!(
            evaluate("9999999 * 999999999999").as_deref(),
            Some("9.99999899999e18")
        );
        assert_eq!(evaluate("1 / 100000000000").as_deref(), Some("1e-11"));
    }

    proptest! {
        #[test]
        fn arbitrary_input_never_panics(input in "\\PC{0,200}") {
            let _ = evaluate(&input);
        }
    }
}
