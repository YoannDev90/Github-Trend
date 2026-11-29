/// The upstream scraper emits HTML-escaped URLs (`?s=40&amp;v=4`), which break
/// image caching keys if left as-is.
pub fn html_unescape(input: &str) -> String {
    if !input.contains('&') {
        return input.to_string();
    }

    let mut out = String::with_capacity(input.len());
    let mut rest = input;

    while let Some(index) = rest.find('&') {
        out.push_str(&rest[..index]);
        rest = &rest[index..];

        let Some(end) = rest.find(';').filter(|end| *end <= 10) else {
            out.push('&');
            rest = &rest[1..];
            continue;
        };

        let entity = &rest[1..end];
        let decoded = match entity {
            "amp" => Some('&'),
            "lt" => Some('<'),
            "gt" => Some('>'),
            "quot" => Some('"'),
            "apos" => Some('\''),
            "nbsp" => Some(' '),
            _ => entity
                .strip_prefix("#x")
                .or_else(|| entity.strip_prefix("#X"))
                .and_then(|hex| u32::from_str_radix(hex, 16).ok())
                .and_then(char::from_u32)
                .or_else(|| {
                    entity
                        .strip_prefix('#')
                        .and_then(|dec| dec.parse::<u32>().ok())
                        .and_then(char::from_u32)
                }),
        };

        match decoded {
            Some(c) => {
                out.push(c);
                rest = &rest[end + 1..];
            }
            None => {
                out.push('&');
                rest = &rest[1..];
            }
        }
    }

    out.push_str(rest);
    out
}

/// Extracts the leading integer of a label such as `"1,608 stars today"`.
pub fn leading_number(input: &str) -> u64 {
    input
        .chars()
        .skip_while(|c| !c.is_ascii_digit())
        .take_while(|c| c.is_ascii_digit() || *c == ',' || *c == ' ' || *c == '\u{a0}')
        .filter(|c| c.is_ascii_digit())
        .collect::<String>()
        .parse()
        .unwrap_or(0)
}

pub fn slug_of(profile_url: &str) -> String {
    profile_url
        .trim_end_matches('/')
        .rsplit('/')
        .next()
        .unwrap_or_default()
        .to_string()
}

/// GitHub sizes avatars through the `s` query parameter, and the trending feed
/// asks for 40 px. The UI draws them at 22 dp, so on a HiDPI screen a 40 px
/// bitmap is stretched and goes muddy; ask for a larger one instead.
pub fn avatar_url(raw: &str, pixels: u32) -> String {
    let unescaped = html_unescape(raw);
    let trimmed = unescaped.trim();
    if trimmed.is_empty() {
        return String::new();
    }

    let (base, query) = trimmed.split_once('?').unwrap_or((trimmed, ""));
    let mut params: Vec<String> = Vec::new();
    let mut sized = false;

    for param in query.split('&').filter(|param| !param.is_empty()) {
        if param.starts_with("s=") {
            params.push(format!("s={pixels}"));
            sized = true;
        } else {
            params.push(param.to_string());
        }
    }
    if !sized {
        params.insert(0, format!("s={pixels}"));
    }

    format!("{base}?{}", params.join("&"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn asks_avatars_for_the_requested_size() {
        assert_eq!(
            avatar_url("https://avatars.githubusercontent.com/u/1?s=40&v=4", 160),
            "https://avatars.githubusercontent.com/u/1?s=160&v=4"
        );
        assert_eq!(
            avatar_url("https://avatars.githubusercontent.com/u/1?s=40&amp;v=4", 160),
            "https://avatars.githubusercontent.com/u/1?s=160&v=4"
        );
        assert_eq!(
            avatar_url("https://avatars.githubusercontent.com/u/1", 160),
            "https://avatars.githubusercontent.com/u/1?s=160"
        );
        assert_eq!(
            avatar_url("https://avatars.githubusercontent.com/u/1?v=4", 160),
            "https://avatars.githubusercontent.com/u/1?s=160&v=4"
        );
        assert_eq!(avatar_url("  ", 160), "");
    }

    #[test]
    fn unescapes_avatar_urls() {
        assert_eq!(
            html_unescape("https://avatars.githubusercontent.com/u/1?s=40&amp;v=4"),
            "https://avatars.githubusercontent.com/u/1?s=40&v=4"
        );
        assert_eq!(html_unescape("a &amp; b &lt;c&gt;"), "a & b <c>");
        assert_eq!(html_unescape("100% & more"), "100% & more");
        assert_eq!(html_unescape("&#39;quoted&#39;"), "'quoted'");
    }

    #[test]
    fn parses_star_deltas() {
        assert_eq!(leading_number("1,608 stars today"), 1608);
        assert_eq!(leading_number("922 stars today"), 922);
        assert_eq!(leading_number("ars today"), 0);
    }

    #[test]
    fn extracts_login_from_profile_url() {
        assert_eq!(slug_of("https://github.com/urmauur"), "urmauur");
        assert_eq!(slug_of("https://github.com/urmauur/"), "urmauur");
    }
}
