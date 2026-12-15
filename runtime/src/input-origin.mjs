// A durable display hint travels with automated input so history and live frames agree.
// The original prompt remains intact after the first line and is still sent to the model. A reader
// with no timeline card to show it in (an export) drops that line with `stripInputOrigin`.
const ORIGIN_PREFIX = '[[pi-origin:';

export function withInputOrigin(prompt, origin) {
  if (!origin || !['job', 'message', 'delegate', 'broadcast'].includes(origin.kind)) return prompt;
  if (typeof origin.label !== 'string' || !origin.label.trim()) return prompt;
  const body = String(origin.body ?? '');
  const message = `${origin.label} asks you: ${body}\n\nAnswer ${origin.label} directly; your reply is returned as-is.`;
  const handoff = `${origin.label} handed you this work: ${body}\n\nDo the work, then answer with what you made, found or decided. Your answer is returned to ${origin.label} verbatim.`;
  const reconstructible = origin.kind === 'job' ? prompt === body
    : origin.kind === 'delegate' ? prompt === handoff : prompt === message;
  const metadata = { kind: origin.kind, label: origin.label, ...(reconstructible ? {} : { body }) };
  return `${ORIGIN_PREFIX}${JSON.stringify(metadata)}]]\n${prompt}`;
}

/** The prompt the model received, without the display hint ahead of it. */
export function stripInputOrigin(prompt) {
  if (typeof prompt !== 'string' || !prompt.startsWith(ORIGIN_PREFIX)) return prompt;
  return prompt.slice(prompt.indexOf('\n') + 1);
}
