'use strict';
// The symbols and the droid, as in the apps. Their home is design/ (Symbol.kt and Droid.kt). A test compares the symbols.

const SYMBOLS = {
  website: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M3 12h18M12 3c-5 5-5 13 0 18M12 3c5 5 5 13 0 18',
  statistics: 'M4 20h16M7 16v-5M12 16V5M17 16V8',
  link: 'M10 14a4 4 0 0 0 5.7 0l3.3-3.3A4 4 0 0 0 13.3 5L12 6.3M14 10a4 4 0 0 0-5.7 0L5 13.3a4 4 0 0 0 5.7 5.7l1.3-1.3',
  settings: 'M4 7h8M18 7h2M15 4.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5M4 17h2M12 17h8M9 14.5a2.5 2.5 0 1 1 0 5 2.5 2.5 0 0 1 0-5',
  people: 'M9 4.5a3.5 3.5 0 1 1 0 7 3.5 3.5 0 0 1 0-7M2.5 20c0-3.5 2.5-5.5 6.5-5.5s6.5 2 6.5 5.5M16 5a3.3 3.3 0 0 1 0 6.3M18 15c2.3 0.7 3.5 2.5 3.5 5',
  page: 'M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6',
  requests: 'M4 8h15M15 4l4 4-4 4M20 16H5M9 12l-4 4 4 4',
  download: 'M12 4v11M7 10.5l5 5 5-5M5 20h14',
  processor: 'M7 7h10v10H7zM10 3v4M14 3v4M10 17v4M14 17v4M3 10h4M3 14h4M17 10h4M17 14h4',
  memory: 'M3 7h18v9H3zM7 10.5v2M12 10.5v2M17 10.5v2M6 16v3M12 16v3M18 16v3',
  storage: 'M12 3.5c4.4 0 8 1.3 8 3s-3.6 3-8 3-8-1.3-8-3 3.6-3 8-3M4 6.5v11c0 1.7 3.6 3 8 3s8-1.3 8-3v-11M4 12c0 1.7 3.6 3 8 3s8-1.3 8-3',
  battery: 'M3 8h15v9H3zM21 11v3M7 11.5v2M11 11.5v2',
  add: 'M12 5v14M5 12h14',
  order: 'M8 5v14M4.5 15.5L8 19l3.5-3.5M16 19V5M12.5 8.5L16 5l3.5 3.5',
  open: 'M13 4h7v7M20 4l-9 9M18 14v5H5V6h5',
  copy: 'M9 9h11v11H9zM5 15H4V4h11v1',
  network: 'M3 9.5c5-4.5 13-4.5 18 0M6.5 13.5c3-2.7 8-2.7 11 0M12 18h0.01',
  cloud: 'M7 18a4.5 4.5 0 0 1-0.5-9A6 6 0 0 1 18 9.5 4.3 4.3 0 0 1 17.5 18z',
  good: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M8 12.2l2.8 2.8L16 9.5',
  warning: 'M12 4l9.5 16h-19zM12 10v4M12 17h0.01',
  failed: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M9 9l6 6M15 9l-6 6',
  stop: 'M7 7h10v10H7z',
  start: 'M8 5l11 7-11 7z',
  refresh: 'M20 11a8 8 0 0 0-14.5-3.5L3 10M3 5v5h5M4 13a8 8 0 0 0 14.5 3.5L21 14M21 19v-5h-5',
  save: 'M12 15V4M7.5 8.5L12 4l4.5 4.5M5 14v6h14v-6',
  phone: 'M7 3h10v18H7zM11 18h2',
  log: 'M5 6h14M5 10h9M5 14h14M5 18h7',
  time: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M12 7v5l3.5 2',
  speed: 'M13 3L5 14h6l-1 7 8-11h-6z',
  country: 'M5 21V4M5 5c5-3 9 3 14 0v9c-5 3-9-3-14 0',
  look: 'M20 14.5A8.5 8.5 0 0 1 9.5 4 8.5 8.5 0 1 0 20 14.5z',
  more: 'M9 5l7 7-7 7',
  update: 'M12 3a9 9 0 1 1 0 18 9 9 0 0 1 0-18M12 16V8M8.5 11.5L12 8l3.5 3.5',
  screen: 'M3 5h18v11H3zM9 20h6M12 16v4',
  back: 'M19 12H5M11 6l-6 6 6 6',
  power: 'M12 3v8M7 6.5a8 8 0 1 0 10 0',
  overview: 'M4 11l8-7 8 7v9H4z',
  key: 'M8 11a4 4 0 1 1 0 8 4 4 0 0 1 0-8M11 12.2L20 4M16 7.5l3 3',
  program: 'M4 5h16v14H4zM8 10l2.5 2.5L8 15M13 15h3',
  branch: 'M6 3v12M18 3a3 3 0 1 1 0 6 3 3 0 0 1 0-6M6 15a3 3 0 1 1 0 6 3 3 0 0 1 0-6M18 9c0 5-4 9-9 9',
};

function svg(tag, attributes, ...children) {
  const element = document.createElementNS('http://www.w3.org/2000/svg', tag);
  for (const [name, value] of Object.entries(attributes)) {
    if (name.startsWith('on')) element.addEventListener(name.slice(2), value);
    // Set from here, because the page's rules forbid styles in the markup.
    else if (name === 'style') Object.assign(element.style, value);
    else if (value != null) element.setAttribute(name, value);
  }
  element.append(...children);
  return element;
}

/** There are always words next to it, so a screen reader skips it. */
function symbol(name, kind = '') {
  return svg('svg', { class: `symbol ${kind}`, viewBox: '0 0 24 24', 'aria-hidden': 'true' }, svg('path', { d: SYMBOLS[name] }));
}

/** The droid of the logo. Its antennas show where somebody is. Asleep, it's grey, with its eyes closed. */
function droid(pose, asleep = false) {
  const line = (d, width, kind = 'body') => svg('path', { d, class: `${kind} line`, 'stroke-width': width });
  const dot = (cx, cy, r, kind) => svg('circle', { cx, cy, r, class: kind });
  const antennas = {
    statistics: () => [line('M20 15v4M32 9v10M44 4v15', 6)],
    settings: () => [line('M24 5v14M40 5v14', 3), dot(24, 13, 4.5, 'body'), dot(40, 8, 4.5, 'body')],
  }[pose]?.() || [line('M24 14v6M40 14v6', 4)];
  // It looks up at the chart, or along the lines of the log.
  const [x, y] = { log: [-3, 0], statistics: [0, -2.5] }[pose] || [0, 0];
  return svg('svg', { class: `droid${asleep ? ' asleep' : ''}`, viewBox: '0 0 64 64', 'aria-hidden': 'true' }, ...antennas,
    svg('rect', { x: 9, y: 20, width: 46, height: 30, rx: 9, class: 'body' }),
    ...(asleep ? [line('M18 33q5 5 10 0M36 33q5 5 10 0', 4, 'eyes'), line('M51 5h8l-8 9h8', 2.5)]
      : [dot(23 + x, 34 + y, 4.3, 'eyes'), dot(41 + x, 34 + y, 4.3, 'eyes')]));
}
