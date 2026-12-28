// Finds words inside everything in the library. The devices put the words of each item next to it on Drive. Same rules as TextIndex.kt.
const safe = s => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), clean = s => s.replace(/\s+/g, ' ');

/** [texts]: { url, notes, text }. */
export function search(query, texts) {
  const whole = clean(query.trim()), words = whole.toLowerCase().split(' ').filter(Boolean);
  if (!words.length || whole.length < 3) return [];
  const phrase = new RegExp(words.map(safe).join('\\s+'), 'i'), word = [...words].sort((a, b) => b.length - a.length)[0];
  return texts.map(({ url, notes, text }) => {
    const all = notes + '\n' + text, low = all.toLowerCase();
    if (words.some(w => !low.includes(w))) return null;
    const hit = phrase.exec(all), at = hit ? hit.index : low.indexOf(word), end = at + (hit ? hit[0].length : word.length);
    const times = re => (all.match(re) || []).length, count = words.length > 1 && hit ? times(new RegExp(phrase.source, 'gi')) : times(new RegExp(safe(word), 'gi'));
    const before = all.slice(Math.max(0, at - 60), at).split(/[\n\f]/).pop(), after = all.slice(end, end + 110).split(/[\n\f]/)[0];
    return { url, count, before: clean(before), match: clean(all.slice(at, end)), after: clean(after), exact: clean(all.slice(at, end) + after.slice(0, 40)),
      page: at > notes.length ? all.slice(notes.length + 1, at).split('\f').length : 0, rank: count + (hit ? 1000 : 0) };
  }).filter(Boolean).sort((a, b) => b.rank - a.rank).slice(0, 40);
}
