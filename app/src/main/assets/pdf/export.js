// Puts the pages of a PDF and the ink that belongs on them into one file. The text of the original stays text.
import { PDFDocument, BlendMode, PDFHexString, PDFName, pushGraphicsState, popGraphicsState, concatTransformationMatrix } from './pdf-lib.mjs';

const get = async name => (await fetch('/' + name)).arrayBuffer();

/** From the overlay's own units, origin at the bottom left, to the page. Pages can be stored turned. */
function place(page, wide, high) {
  const b = page.getCropBox(), turn = ((page.getRotation().angle % 360) + 360) % 360, side = turn % 180 ? b.height : b.width, s = side / wide, h = high * s;
  if (turn === 90) return [0, s, -s, 0, b.x + h, b.y];
  if (turn === 180) return [-s, 0, 0, -s, b.x + b.width, b.y + h];
  if (turn === 270) return [0, -s, s, 0, b.x + b.width - h, b.y + b.height];
  return [s, 0, 0, s, b.x, b.y + b.height - h];
}

try {
  const job = JSON.parse(new TextDecoder().decode(await get('job.json')));
  let out;
  if (job.bases === 1) out = await PDFDocument.load(await get('base0.pdf'));
  else {
    out = await PDFDocument.create();
    for (let i = 0; i < job.bases; i++) { const [p] = await out.copyPages(await PDFDocument.load(await get(`base${i}.pdf`)), [0]); out.addPage(p); }
  }
  const pages = out.getPages(), inked = job.pages.map((p, i) => ({ ...p, page: pages[i] })).filter(p => p.page && p.overlay !== undefined);
  if (inked.length) {
    const numbers = inked.map(p => p.overlay), under = await out.embedPdf(await get('under.pdf'), numbers), over = await out.embedPdf(await get('over.pdf'), numbers);
    inked.forEach((p, i) => {
      p.page.pushOperators(pushGraphicsState(), concatTransformationMatrix(...place(p.page, p.width, p.height)));
      p.page.drawPage(under[i], { x: 0, y: 0, width: p.width, height: p.height, blendMode: BlendMode.Multiply });
      p.page.drawPage(over[i], { x: 0, y: 0, width: p.width, height: p.height });
      p.page.pushOperators(popGraphicsState());
      for (const c of p.comments || []) {
        const [a, b, d, e, f, g] = place(p.page, p.width, p.height), at = (x, y) => [a * x + d * y + f, b * x + e * y + g];
        const [x1, y1] = at(c.x, p.height - c.y), [x2, y2] = at(c.x + 24, p.height - c.y - 24);
        const note = out.context.obj({ Type: 'Annot', Subtype: 'Text', Rect: [Math.min(x1, x2), Math.min(y1, y2), Math.max(x1, x2), Math.max(y1, y2)], Name: 'Comment', C: [.95, .65, .12], F: 4 });
        note.set(PDFName.of('Contents'), PDFHexString.fromText(c.text));
        p.page.node.addAnnot(out.context.register(note));
      }
    });
  }
  if (job.title) out.setTitle(job.title);
  const bytes = await out.save(), step = 3 << 17;
  for (let i = 0; i < bytes.length; i += step) {
    let s = ''; const part = bytes.subarray(i, i + step);
    for (let j = 0; j < part.length; j += 8192) s += String.fromCharCode(...part.subarray(j, j + 8192));
    ElioExport.part(btoa(s));
  }
  ElioExport.done();
} catch (e) { ElioExport.failed(/encrypt/i.test(String(e)) ? 'protected' : String(e?.message || e)); }
