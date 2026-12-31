//! [shengji] Context biasing from a user-written list of hotwords, including scripts written without spaces.
//!
//! The upstream path treats its input as free text: it splits on spaces only, drops words under three characters
//! and always encodes with a leading `▁`. Chinese output carries `▁` only at the start of a sentence, so a hotword
//! in the middle of one never matched. Here entries containing CJK characters are taken as explicit phrases and
//! encoded the way the model writes them; other entries keep the upstream extraction.

use alloc::string::String;
use alloc::vec::Vec;

use super::{BpeEncoder, ContextGraph, DEFAULT_CONTEXT_SCORE, MAX_PHRASES, extract_phrases, find_edge, title_case, to_lower};

/// Bonus per CJK character. Measured on 100 synthetic Chinese clips with beam 4: recognized hotwords went from 57
/// to 91, and none of 30 near-homophones replaced an everyday word (5.0 started to).
pub const HOTWORD_CHAR_SCORE: f32 = 4.0;

/// Characters of one phrase that earn the full bonus; longer phrases share the same total.
const FULL_BONUS_CHARS: usize = 6;
const MAX_HOTWORDS: usize = 64;
const MAX_CHARS: usize = 20;
/// Segmentations kept per phrase, and per run inside it.
const MAX_VARIANTS: usize = 12;
const MAX_RUN_VARIANTS: usize = 4;

type Seq = Vec<(u32, f32)>;

/// A letter of a script written without spaces (CJK ideographs and kana; Hangul is spaced).
fn spaceless(c: char) -> bool {
    matches!(c, '\u{3005}'..='\u{3007}' | '\u{3041}'..='\u{30FF}' | '\u{3400}'..='\u{4DBF}' | '\u{4E00}'..='\u{9FFF}'
        | '\u{F900}'..='\u{FAFF}' | '\u{20000}'..='\u{3FFFF}')
        && c != '・'
}

fn is_dot(c: char) -> bool {
    matches!(c, '·' | '・' | '•' | '‧')
}

fn separator(c: char) -> bool {
    matches!(c, ',' | '，' | '、' | ';' | '；' | '|' | '｜' | '\n' | '\r' | '。' | '！' | '？')
}

/// Splits the list into (spaceless-script phrases, the remaining text). Spaces separate entries only next to a
/// spaceless-script character, so "Pavel Durov" stays together for the upstream extraction.
pub(crate) fn split(text: &str) -> (Vec<String>, String) {
    let mut cjk: Vec<String> = Vec::new();
    let mut other = String::new();
    let mut push = |w: &str| {
        if w.chars().any(spaceless) {
            let w: String = w
                .trim_matches(|c: char| !c.is_alphanumeric())
                .chars()
                .map(|c| if is_dot(c) { '·' } else { c })
                .collect();
            let n = w.chars().filter(|c| c.is_alphanumeric()).count();
            if (2..=MAX_CHARS).contains(&n) && cjk.len() < MAX_HOTWORDS && !cjk.contains(&w) {
                cjk.push(w);
            }
        } else if !w.is_empty() {
            other.push_str(w);
            other.push(' ');
        }
    };
    for part in text.split(separator) {
        let words: Vec<&str> = part.split_whitespace().collect();
        let mut start = 0;
        for i in 0..words.len() {
            let cut = i + 1 == words.len()
                || words[i].chars().any(spaceless)
                || words[i + 1].chars().any(spaceless);
            if cut {
                push(&words[start..=i].join(" "));
                start = i + 1;
            }
        }
    }
    (cjk, other)
}

#[derive(Clone, Copy, PartialEq)]
enum Kind {
    Cjk,
    Latin,
    Digit,
    Dot,
}

fn kind(c: char) -> Option<Kind> {
    if spaceless(c) {
        Some(Kind::Cjk)
    } else if c.is_ascii_digit() {
        Some(Kind::Digit)
    } else if c == '·' {
        Some(Kind::Dot)
    } else if c.is_alphanumeric() {
        Some(Kind::Latin)
    } else {
        None
    }
}

fn runs(w: &str) -> Option<Vec<(Kind, Vec<char>)>> {
    let mut out: Vec<(Kind, Vec<char>)> = Vec::new();
    for c in w.chars() {
        let k = kind(c)?;
        match out.last_mut() {
            Some((last, r)) if *last == k && k != Kind::Dot => r.push(c),
            _ => out.push((k, vec![c])),
        }
    }
    Some(out)
}

/// The spaceless-script pieces of one language, sorted by their text.
struct Pieces {
    plain: Vec<(Vec<char>, u32)>,
    spaced: Vec<(Vec<char>, u32)>, // written with a leading ▁
    multi: Vec<(Vec<char>, u32)>,  // plain pieces of several characters
    space: Option<u32>,
    dot: Option<u32>,
}

impl Pieces {
    fn new(bpe: &BpeEncoder) -> Self {
        let mut p = Pieces { plain: Vec::new(), spaced: Vec::new(), multi: Vec::new(), space: None, dot: None };
        for &id in &bpe.allowed {
            let s = bpe.pieces[id as usize].as_str();
            match s {
                "▁" => p.space = p.space.or(Some(id)),
                "·" => p.dot = p.dot.or(Some(id)),
                _ => {
                    let (body, list) = match s.strip_prefix('▁') {
                        Some(b) => (b, &mut p.spaced),
                        None => (s, &mut p.plain),
                    };
                    if !body.is_empty() && body.chars().all(spaceless) {
                        list.push((body.chars().collect(), id));
                    }
                }
            }
        }
        for list in [&mut p.plain, &mut p.spaced] {
            list.sort();
            list.dedup_by(|b, a| a.0 == b.0);
        }
        p.multi = p.plain.iter().filter(|(c, _)| c.len() > 1).cloned().collect();
        p
    }

    fn find(list: &[(Vec<char>, u32)], c: &[char]) -> Option<u32> {
        list.binary_search_by(|(k, _)| k.as_slice().cmp(c)).ok().map(|i| list[i].1)
    }

    /// Pieces of `list` that `r` starts with, longest first: (length, id).
    fn at(list: &[(Vec<char>, u32)], r: &[char]) -> Vec<(usize, u32)> {
        (1..=r.len().min(8)).rev().filter_map(|n| Self::find(list, &r[..n]).map(|id| (n, id))).collect()
    }

    /// Up to `MAX_RUN_VARIANTS` segmentations of `r`, fewest pieces first, plus the one-character-each form.
    fn segment(&self, r: &[char]) -> Vec<Vec<(u32, usize)>> {
        // best[i]: segmentations of r[i..], fewest pieces first
        let mut best: Vec<Vec<Vec<(u32, usize)>>> = vec![Vec::new(); r.len() + 1];
        best[r.len()].push(Vec::new());
        for i in (0..r.len()).rev() {
            let mut here = Vec::new();
            for (n, id) in Self::at(&self.plain, &r[i..]) {
                for rest in &best[i + n] {
                    let mut v = Vec::with_capacity(rest.len() + 1);
                    v.push((id, n));
                    v.extend_from_slice(rest);
                    here.push(v);
                }
            }
            here.sort_by_key(|v| v.len());
            here.truncate(MAX_RUN_VARIANTS);
            best[i] = here;
        }
        let mut out = core::mem::take(&mut best[0]);
        let single: Option<Vec<(u32, usize)>> = r.iter().map(|c| Self::find(&self.plain, &[*c]).map(|id| (id, 1))).collect();
        if let Some(s) = single {
            if !out.contains(&s) {
                out.truncate(MAX_RUN_VARIANTS - 1);
                out.push(s);
            }
        }
        out
    }
}

fn weigh(v: &[(u32, usize)], per: f32) -> Seq {
    v.iter().map(|&(id, n)| (id, per * n as f32)).collect()
}

fn concat(a: &[Seq], b: &[Seq]) -> Vec<Seq> {
    let mut out = Vec::new();
    for x in a {
        for y in b {
            if out.len() < MAX_RUN_VARIANTS * 2 {
                out.push(x.iter().chain(y).copied().collect());
            }
        }
    }
    out
}

/// Every way the model is likely to write `w`.
fn encode(w: &str, bpe: &BpeEncoder, p: &Pieces, score: f32) -> Vec<Seq> {
    let Some(runs) = runs(w) else { return Vec::new() };
    let chars = w.chars().filter(|&c| spaceless(c)).count();
    let per = score * chars.min(FULL_BONUS_CHARS) as f32 / chars.max(1) as f32;
    let latin = |ids: Vec<u32>| -> Seq { ids.into_iter().map(|id| (id, DEFAULT_CONTEXT_SCORE)).collect() };

    let mut seqs: Vec<Seq> = vec![Vec::new()];
    for (i, (k, r)) in runs.iter().enumerate() {
        let prev = if i > 0 { Some(runs[i - 1].0) } else { None };
        let text: String = r.iter().collect();
        let mut opts: Vec<Seq> = Vec::new();
        match k {
            Kind::Cjk => {
                let segs = p.segment(r);
                if segs.is_empty() {
                    return Vec::new();
                }
                // After a Latin word the model writes a space: "▁|Q|Q|▁|音|乐".
                let after_latin = prev == Some(Kind::Latin);
                if after_latin {
                    let Some(sp) = p.space else { return Vec::new() };
                    opts.extend(segs.iter().map(|s| {
                        let mut v = vec![(sp, 0.0)];
                        v.extend(weigh(s, per));
                        v
                    }));
                } else {
                    opts.extend(segs.iter().map(|s| weigh(s, per)));
                }
                if prev.is_none() || after_latin {
                    for (n, id) in Pieces::at(&p.spaced, r) {
                        let head = (id, per * n as f32);
                        if n == r.len() {
                            opts.push(vec![head]);
                        } else if let Some(rest) = p.segment(&r[n..]).first() {
                            let mut v = vec![head];
                            v.extend(weigh(rest, per));
                            opts.push(v);
                        }
                    }
                }
            }
            Kind::Latin => {
                // Latin words inside Chinese text start with ▁: "小|米|▁S|U|7".
                let lower = to_lower(&text);
                let mut forms = vec![text.clone()];
                for f in [title_case(&lower), lower] {
                    if !forms.contains(&f) {
                        forms.push(f);
                    }
                }
                for f in forms {
                    if let Some(ids) = bpe.encode_word(&f) {
                        opts.push(latin(ids));
                    }
                }
            }
            Kind::Digit => {
                // Digits stick to the text before them; at the start either form occurs.
                if let Some(ids) = bpe.encode_pieces(&text) {
                    opts.push(latin(ids));
                }
                if prev.is_none() {
                    if let Some(ids) = bpe.encode_word(&text) {
                        opts.push(latin(ids));
                    }
                }
            }
            Kind::Dot => {
                if let Some(d) = p.dot {
                    opts.push(vec![(d, 0.0)]);
                }
                opts.push(Vec::new());
            }
        }
        if opts.is_empty() {
            return Vec::new();
        }
        seqs = concat(&seqs, &opts);
    }

    // A piece shared with the neighbouring text: "这|是一|加|手|机" for 一加手机, "人的" after a phrase ending in 人.
    let mut extra: Vec<Seq> = Vec::new();
    if let [(Kind::Cjk, r)] = runs.as_slice() {
        if r.len() >= 3 {
            for (c, id) in &p.multi {
                for n in 1..c.len().min(r.len()) {
                    let w = (*id, per * n as f32);
                    if c[c.len() - n..] == r[..n] {
                        if let Some(rest) = p.segment(&r[n..]).first() {
                            let mut v = vec![w];
                            v.extend(weigh(rest, per));
                            extra.push(v);
                        }
                    }
                    if c[..n] == r[r.len() - n..] {
                        if let Some(head) = p.segment(&r[..r.len() - n]).first() {
                            let mut v = weigh(head, per);
                            v.push(w);
                            extra.push(v);
                        }
                    }
                }
            }
        }
    }
    seqs.extend(extra);
    seqs.truncate(MAX_VARIANTS);
    seqs.retain(|s| !s.is_empty() && s.len() <= 32);
    seqs
}

impl ContextGraph {
    /// [shengji] Context graph for a list of hotwords separated by commas, 、, semicolons, line breaks or spaces.
    /// `score <= 0` uses [`HOTWORD_CHAR_SCORE`] per CJK character.
    pub fn from_hotwords(pieces: &[String], allowed_ids: &[u32], text: &str, score: f32) -> Option<Self> {
        let score = if score > 0.0 && score.is_finite() { score } else { HOTWORD_CHAR_SCORE };
        let (cjk, other) = split(text);
        let bpe = BpeEncoder::new(pieces, allowed_ids);
        let mut seqs: Vec<Seq> = Vec::new();
        let mut bits: Vec<u64> = Vec::new();

        if !cjk.is_empty() {
            let p = Pieces::new(&bpe);
            if !p.plain.is_empty() {
                let mut k = 0;
                for w in &cjk {
                    let found = encode(w, &bpe, &p, score);
                    if found.is_empty() {
                        continue;
                    }
                    for s in found {
                        seqs.push(s);
                        bits.push(1u64 << (k % 64));
                    }
                    k += 1;
                }
            }
        }

        for w in extract_phrases(pieces, allowed_ids, &[(other.as_str(), 2.0)], MAX_PHRASES) {
            let lower = to_lower(&w);
            let titled = title_case(&lower);
            for v in [w, lower, titled] {
                if let Some(ids) = bpe.encode_phrase(&v) {
                    if (2..=12).contains(&ids.len()) {
                        seqs.push(ids.into_iter().map(|id| (id, DEFAULT_CONTEXT_SCORE)).collect());
                        bits.push(0);
                    }
                }
            }
        }

        if seqs.is_empty() {
            return None;
        }
        let mut g = Self::from_weighted_seqs(&seqs, pieces.len());
        if bits.iter().any(|&b| b != 0) {
            g.once = vec![0; g.nodes.len()];
            for (s, &b) in seqs.iter().zip(&bits) {
                let mut cur = 0usize;
                for &(t, _) in s {
                    match find_edge(&g.nodes[cur].edges, t) {
                        Some(n) => cur = n as usize,
                        None => break,
                    }
                }
                g.once[cur] |= b;
            }
        }
        Some(g)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn vocab() -> (Vec<String>, Vec<u32>) {
        let mut pieces: Vec<String> = vec![String::from("<pad>"); 13]; // id 12 is reserved
        pieces.extend(["▁", "Q", "1", "4", "我", "中国", "▁我", "是一", "中", "国", "银", "行", "加", "手", "机", "音", "乐",
            "比", "尔", "盖", "茨", "·", "▁t", "iny", "as", "r", "，"]
            .iter()
            .map(|s| String::from(*s)));
        let ids = (1..pieces.len() as u32).collect();
        (pieces, ids)
    }

    fn gain(g: &ContextGraph, pieces: &[String], text: &str) -> f32 {
        let (mut st, mut used, mut sum) = (0u16, 0u64, 0.0);
        for t in text.split('|') {
            let id = pieces.iter().position(|p| p == t).unwrap() as u32;
            let (n, d, u) = g.step_once(st, used, id);
            st = n;
            used = u;
            sum += d;
        }
        sum + g.finalize(st)
    }

    #[test]
    fn splits_lists() {
        let (cjk, other) = split("张三，李四、王五;赵六\n《孙七》 周八,Pavel Durov,单");
        assert_eq!(cjk, ["张三", "李四", "王五", "赵六", "孙七", "周八"]);
        assert_eq!(other.trim(), "Pavel Durov");
    }

    #[test]
    fn matches_inside_sentences_in_any_segmentation() {
        let (p, ids) = vocab();
        let g = ContextGraph::from_hotwords(&p, &ids, "中国银行", 1.0).unwrap();
        assert_eq!(gain(&g, &p, "▁|我|中国|银|行|，"), 4.0);
        assert_eq!(gain(&g, &p, "我|中|国|银|行"), 4.0);
        assert_eq!(gain(&g, &p, "我|中国|银|手"), 0.0);
        assert_eq!(gain(&g, &p, "中国|银|行|，|中国|银|行"), 4.0); // once per segment
    }

    #[test]
    fn handles_short_mixed_and_dotted_phrases() {
        let (p, ids) = vocab();
        let g = ContextGraph::from_hotwords(&p, &ids, "我行 QQ音乐 手机14 比尔·盖茨 中国 tinyasr", 1.0).unwrap();
        assert_eq!(gain(&g, &p, "▁我|行"), 2.0);
        assert_eq!(gain(&g, &p, "手|我|行"), 2.0);
        assert!(gain(&g, &p, "▁|Q|Q|▁|音|乐") > 2.0);
        assert!(gain(&g, &p, "手|机|1|4") > 2.0);
        assert_eq!(gain(&g, &p, "比|尔|·|盖|茨"), 4.0);
        assert_eq!(gain(&g, &p, "比|尔|盖|茨"), 4.0);
        assert_eq!(gain(&g, &p, "中国"), 2.0);
        assert!((gain(&g, &p, "▁t|iny|as|r") - 4.0 * DEFAULT_CONTEXT_SCORE).abs() < 1e-4);
    }

    #[test]
    fn unknown_characters_and_junk() {
        let (p, ids) = vocab();
        assert!(ContextGraph::from_hotwords(&p, &ids, "喆喆", 0.0).is_none());
        assert!(ContextGraph::from_hotwords(&p, &ids, "", 0.0).is_none());
        for s in ["，，、", "中@国", "····中", "中国🎉银行", "中中中中中中中中中中中中中中中中中中中中中中中"] {
            let _ = ContextGraph::from_hotwords(&p, &ids, s, f32::NAN);
        }
    }
}
