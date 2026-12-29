/**
 * GSM-7 validation and single-part SMS rendering.
 *
 * VimaSMS never sends multipart messages: the template must fit in one GSM-7
 * segment (<= 160 septets) after substitution. Extension-table characters
 * count as two septets, matching how carriers count parts.
 */

const GSM7_BASIC =
  "@£$¥èéùìòÇ\nØø\rÅåΔ_ΦΓΛΩΠΨΣΘΞÆæßÉ !\"#¤%&'()*+,-./0123456789:;<=>?¡ABCDEFGHIJKLMNOPQRSTUVWXYZÄÖÑÜ§¿abcdefghijklmnopqrstuvwxyzäöñüà";
const GSM7_EXT = '^{}\\[~]|€\f';

const BASIC_SET = new Set(GSM7_BASIC);
const EXT_SET = new Set(GSM7_EXT);

export function gsm7Septets(text: string): number | null {
  let count = 0;
  for (const ch of text) {
    if (BASIC_SET.has(ch)) count += 1;
    else if (EXT_SET.has(ch)) count += 2;
    else return null;
  }
  return count;
}

export const MAX_SMS_SEPTETS = 160;

/** Removes characters a GSM-7 SMS cannot carry and collapses whitespace. */
export function toGsm7(text: string): string {
  let out = '';
  for (const ch of text) {
    if (BASIC_SET.has(ch) || EXT_SET.has(ch)) out += ch;
    else if (/\s/.test(ch)) out += ' ';
  }
  return out.replace(/[ \t]+/g, ' ').trim();
}

export interface SmsTemplateVars {
  name: string;
  date: string;
  className: string;
  section: string;
}

export function validateTemplate(template: string): void {
  const sample = template
    .replaceAll('{name}', 'Student Name')
    .replaceAll('{date}', '29 Dec')
    .replaceAll('{class}', 'II PUC')
    .replaceAll('{section}', 'Commerce A');
  if (gsm7Septets(sample) === null) {
    throw new Error('SMS_TEMPLATE contains characters outside GSM-7');
  }
  const length = gsm7Septets(sample) ?? Infinity;
  if (length > MAX_SMS_SEPTETS) {
    throw new Error(
      `SMS_TEMPLATE renders to ${length} GSM-7 septets; must be <= ${MAX_SMS_SEPTETS} (one part)`,
    );
  }
}

export function renderSms(template: string, vars: SmsTemplateVars): string {
  const safeName = toGsm7(vars.name) || 'Student';
  const safeClass = toGsm7(vars.className);
  const safeSection = toGsm7(vars.section);
  const message = toGsm7(
    template
      .replaceAll('{name}', safeName)
      .replaceAll('{date}', toGsm7(vars.date))
      .replaceAll('{class}', safeClass)
      .replaceAll('{section}', safeSection),
  );
  if (!message) throw new Error('Rendered SMS is empty');
  const septets = gsm7Septets(message);
  if (septets === null) throw new Error('Rendered SMS is not GSM-7');
  if (septets > MAX_SMS_SEPTETS) {
    throw new Error(
      `Rendered SMS is ${septets} GSM-7 septets; must be <= ${MAX_SMS_SEPTETS}`,
    );
  }
  // Single-part message: one SMS part.
  return message;
}

export function smsParts(message: string): number {
  const septets = gsm7Septets(message);
  if (septets === null) throw new Error('Message is not GSM-7');
  if (septets > MAX_SMS_SEPTETS) throw new Error('Message exceeds one SMS part');
  return 1;
}
