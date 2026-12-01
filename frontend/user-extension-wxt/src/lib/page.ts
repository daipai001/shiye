export function extractPageContent(): string {
  try {
    const clone = document.cloneNode(true) as Document;
    clone
      .querySelectorAll('script,style,noscript,iframe,svg,canvas,nav,header,footer,aside,form')
      .forEach((node) => node.remove());
    const root = clone.querySelector('article,main,[role=main]') || clone.body;
    const text = (root as HTMLElement | null)?.innerText || document.body.innerText || '';
    return text
      .replace(/\u00A0/g, ' ')
      .replace(/\r\n/g, '\n')
      .replace(/\n{3,}/g, '\n\n')
      .trim()
      .slice(0, 500000);
  } catch {
    return '';
  }
}

export function pageTitle(): string {
  return document.title || location.hostname || location.href;
}
