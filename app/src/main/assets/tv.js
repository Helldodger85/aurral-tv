// Aurral TV page helper: D-pad spatial navigation, focus styling and desktop viewport.
// Injected by MainActivity; talks back only through return values.
(function () {
  'use strict';
  if (window.__aurralTv) return;

  var CANDIDATES = 'a[href],button,input:not([type=hidden]),select,textarea,summary,' +
    '[tabindex]:not([tabindex="-1"]),[role=button],[role=tab],[role=menuitem],' +
    '[role=menuitemradio],[role=menuitemcheckbox],[role=option],[role=link],' +
    '[role=slider],[role=switch],[role=checkbox]';
  // Chrome around the page content. Up/Down stay inside a zone until it runs out.
  // Match class names from their start: Aurral's page wrapper is "app-content--sidebar-full".
  var SIDEBAR = 'aside,[class^="sidebar"],[class*=" sidebar"]';
  var ZONES = 'header,nav,footer,.global-player,' + SIDEBAR;
  var OVERLAYS = 'dialog[open],[aria-modal=true],[role=menu],[role=listbox]';

  var current = null;
  var lastRect = null;
  var opener = null; // what had focus before a menu or dialog took it

  function visible(el) {
    if (el.disabled || el.closest('[inert],[aria-hidden="true"]')) return false;
    // Drag handles are for mice.
    if (el.matches('[role=separator],[aria-label^="Resize"]')) return false;
    var r = el.getBoundingClientRect();
    if (r.width < 4 || r.height < 4) return false;
    var s = getComputedStyle(el);
    return s.visibility !== 'hidden' && s.display !== 'none';
  }

  // Something drawn on top of an on-screen element (a drawer, a backdrop) hides it from the D-pad.
  function covered(el, r) {
    var x = r.left + r.width / 2, y = r.top + r.height / 2;
    if (x < 0 || y < 0 || x >= innerWidth || y >= innerHeight) return false;
    var hit = document.elementFromPoint(x, y);
    if (!hit || el.contains(hit) || hit.contains(el)) return false;
    var card = el.closest('.music-card');
    if (card && card.contains(hit)) return false;
    // Fixed bars over scrolled content are not a reason to skip it: it gets scrolled into view.
    return !hit.closest(ZONES);
  }

  // A music card is one stop, not three (name, preview, menu). Hold OK for its options.
  function cardPrimary(card) {
    return card.querySelector('.card-link') || card.querySelector('a[href],button');
  }

  function box(el) {
    var card = el.closest('.music-card');
    return (card && cardPrimary(card) === el ? card : el).getBoundingClientRect();
  }

  function overlay() {
    var all = document.querySelectorAll(OVERLAYS);
    for (var i = all.length - 1; i >= 0; i--) {
      if (visible(all[i]) && all[i].querySelector(CANDIDATES)) return all[i];
    }
    return null;
  }

  function candidates() {
    var root = overlay() || document;
    return Array.prototype.filter.call(root.querySelectorAll(CANDIDATES), function (el) {
      var card = el.closest('.music-card');
      if (card && cardPrimary(card) !== el) return false;
      return visible(el) && !covered(el, box(el));
    });
  }

  // Page content is one zone. Outside it, the outermost bar (sidebar, header, player) is the zone.
  function zoneOf(el) {
    if (el.closest('.app-main')) return document.body;
    // Anything else (notifications and the like) is kept apart from the page content.
    var zone = document.documentElement;
    for (var n = el; n && n !== document.body; n = n.parentElement) {
      if (n.matches(ZONES)) zone = n;
    }
    return zone;
  }

  function gap(a1, a2, b1, b2) { return Math.max(0, Math.max(b1 - a2, a1 - b2)); }

  // Lower is better; null means the element is not in that direction.
  function score(from, to, dir) {
    var fx = (from.left + from.right) / 2, fy = (from.top + from.bottom) / 2;
    var tx = (to.left + to.right) / 2, ty = (to.top + to.bottom) / 2;
    var vertical = dir === 'up' || dir === 'down';
    var ahead = dir === 'down' ? ty - fy : dir === 'up' ? fy - ty : dir === 'right' ? tx - fx : fx - tx;
    var primary = dir === 'down' ? to.top - from.bottom : dir === 'up' ? from.top - to.bottom
      : dir === 'right' ? to.left - from.right : from.left - to.right;
    var size = vertical ? from.height : from.width;
    if (ahead <= 2 || primary < -Math.min(size, vertical ? to.height : to.width) / 2) return null;
    var side = vertical ? gap(from.left, from.right, to.left, to.right)
      : gap(from.top, from.bottom, to.top, to.bottom);
    var centre = vertical ? Math.abs(tx - fx) : Math.abs(ty - fy);
    return { side: side, value: Math.max(0, primary) + side * 3 + centre * 0.15 + ahead * 0.01 };
  }

  function best(from, list, dir, needOverlap) {
    var winner = null, low = Infinity;
    list.forEach(function (el) {
      var s = score(from, box(el), dir);
      if (s && !(needOverlap && s.side > 0) && s.value < low) { low = s.value; winner = el; }
    });
    return winner;
  }

  function find(dir) {
    var from = box(current);
    var zone = zoneOf(current);
    var all = candidates().filter(function (el) { return el !== current; });
    var same = all.filter(function (el) { return zoneOf(el) === zone; });
    var other = all.filter(function (el) { return zoneOf(el) !== zone; });
    if (dir === 'left' || dir === 'right') {
      // Stay on the row; only then hop to the sidebar or back to the content.
      return best(from, same, dir, true) || best(from, other, dir, false);
    }
    return best(from, same, dir, false);
  }

  function scroller() {
    var el = current && current.parentElement;
    while (el && el !== document.body) {
      var s = getComputedStyle(el);
      if (/(auto|scroll)/.test(s.overflowY) && el.scrollHeight > el.clientHeight + 4) return el;
      el = el.parentElement;
    }
    return document.querySelector('.app-main') || document.scrollingElement;
  }

  function focus(el) {
    if (!el) return false;
    var layer = overlay();
    if (layer && layer.contains(el) && current && !layer.contains(current)) opener = current;
    clearMarks();
    current = el;
    var card = el.closest('.music-card');
    var lift = card && cardPrimary(card) === el ? card : el;
    el.setAttribute('data-tv-focus', '');
    var r = lift.getBoundingClientRect();
    // No scaling inside <nav>: Aurral measures the genre pills and hides any that "overflow".
    lift.setAttribute('data-tv-lift', el.closest('nav') ? 'flat' : r.width > 420 ? 'row' : 'item');
    el.focus({ preventScroll: true });
    lift.scrollIntoView({ block: 'nearest', inline: 'nearest' });
    lastRect = lift.getBoundingClientRect();
    return true;
  }

  function clearMarks() {
    document.querySelectorAll('[data-tv-focus],[data-tv-lift]').forEach(function (n) {
      n.removeAttribute('data-tv-focus');
      n.removeAttribute('data-tv-lift');
    });
  }

  // React re-renders can remove the focused element; pick the closest survivor.
  function ensureCurrent() {
    var root = overlay();
    if (current && current.isConnected && visible(current) && (!root || root.contains(current))) return true;
    if (!root && opener && opener.isConnected && visible(opener)) {
      focus(opener);
      opener = null;
      return false;
    }
    var list = candidates();
    if (!list.length) return false;
    var target;
    if (lastRect && !root) {
      target = list.reduce(function (a, b) { return dist(box(b)) < dist(box(a)) ? b : a; });
    } else {
      // Start in the page content, not on a header button or a notification.
      var main = list.filter(function (el) {
        var r = box(el);
        return el.closest('.app-main') && r.bottom > 0 && r.top < innerHeight;
      });
      target = main[0] || list[0];
    }
    focus(target);
    return false;
  }

  function dist(r) {
    return Math.hypot(r.left - lastRect.left, r.top - lastRect.top);
  }

  function adjustSlider(dir) {
    if (dir !== 'left' && dir !== 'right') return false;
    var el = current;
    var isRange = el.tagName === 'INPUT' && el.type === 'range';
    if (!isRange && el.getAttribute('role') !== 'slider') return false;
    // At either end of its travel, let focus move on past the slider.
    if (isRange && Number(el.max) > 0 &&
        Number(el.value) === Number(dir === 'left' ? el.min || 0 : el.max)) return false;
    var key = dir === 'left' ? 'ArrowLeft' : 'ArrowRight';
    var handled = !el.dispatchEvent(new KeyboardEvent('keydown', { key: key, code: key, bubbles: true, cancelable: true }));
    if (!handled && isRange) {
      var min = Number(el.min || 0), max = Number(el.max || 100);
      var step = Math.max(Number(el.step) || 1, (max - min) / 20);
      var next = Math.min(max, Math.max(min, Number(el.value) + (dir === 'left' ? -step : step)));
      Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(el, String(next));
      el.dispatchEvent(new Event('input', { bubbles: true }));
      el.dispatchEvent(new Event('change', { bubbles: true }));
    }
    return true;
  }

  function move(dir) {
    // The first press on a fresh page only shows where focus is.
    if (!ensureCurrent()) return true;
    if (adjustSlider(dir)) return true;
    var next = find(dir);
    if (next) return focus(next);
    if (dir === 'up' || dir === 'down') {
      // From the header or sidebar there is nothing to scroll: go straight into the page.
      if (zoneOf(current) !== document.body) {
        var here = zoneOf(current);
        return focus(best(box(current), candidates().filter(function (el) { return zoneOf(el) !== here; }), dir, false));
      }
      var s = scroller();
      var before = s.scrollTop;
      s.scrollTop += (dir === 'down' ? 1 : -1) * s.clientHeight * 0.45;
      // More content may now be rendered (virtualised lists, lazy sections).
      next = find(dir);
      if (next) return focus(next);
      if (s.scrollTop !== before) return true;
      // Content exhausted: cross into the header or the player bar.
      var zone = zoneOf(current);
      next = best(box(current), candidates().filter(function (el) {
        var z = zoneOf(el);
        return z !== zone && !z.matches(SIDEBAR);
      }), dir, false);
      return focus(next);
    }
    return false;
  }

  function mouse(el, type, Ctor, extra) {
    var r = el.getBoundingClientRect();
    var init = { bubbles: true, cancelable: true, view: window, button: 0,
      clientX: r.left + r.width / 2, clientY: r.top + r.height / 2 };
    for (var k in extra) init[k] = extra[k];
    el.dispatchEvent(new Ctor(type, init));
  }

  // Returns "tap:x,y" (fractions of the screen) when Android has to tap for real,
  // which is the only way to open the TV keyboard.
  function activate() {
    if (!ensureCurrent()) return 'ok';
    var el = current;
    var typing = el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable ||
      (el.tagName === 'INPUT' && !/^(button|submit|checkbox|radio|range|reset|file|color)$/.test(el.type));
    if (typing) {
      var r = el.getBoundingClientRect();
      return 'tap:' + ((r.left + r.width / 2) / innerWidth) + ',' + ((r.top + r.height / 2) / innerHeight);
    }
    var pointer = { pointerId: 1, pointerType: 'mouse', isPrimary: true };
    mouse(el, 'pointerdown', PointerEvent, pointer);
    mouse(el, 'mousedown', MouseEvent);
    mouse(el, 'pointerup', PointerEvent, pointer);
    mouse(el, 'mouseup', MouseEvent);
    el.click();
    return 'ok';
  }

  // Hold OK: the same as a right-click, which opens Aurral's item menu.
  function menu() {
    if (!ensureCurrent()) return false;
    opener = current;
    mouse(current.closest('.music-card,[data-library-menu-target]') || current, 'contextmenu', MouseEvent, { button: 2 });
    return true;
  }

  // Back closes an open menu or dialog before it leaves the page.
  function dismiss() {
    if (!overlay()) return false;
    var target = document.activeElement || document.body;
    target.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', code: 'Escape', bubbles: true, cancelable: true }));
    setTimeout(ensureCurrent, 250);
    return true;
  }

  // Lay the page out `width` CSS pixels wide, like a desktop window.
  function viewport(width, scale) {
    var meta = document.querySelector('meta[name=viewport]');
    if (!meta) {
      meta = document.createElement('meta');
      meta.name = 'viewport';
      document.head.appendChild(meta);
    }
    var content = 'width=' + width + ', initial-scale=' + scale + ', minimum-scale=' + scale +
      ', maximum-scale=' + scale;
    if (meta.content !== content) meta.content = content;
  }

  // Cards and rows that are only clickable <div>s get a tabindex so they can be focused.
  function tag() {
    document.querySelectorAll('div,li,article,tr,span,img').forEach(function (el) {
      if (el.hasAttribute('tabindex') || getComputedStyle(el).cursor !== 'pointer') return;
      var parent = el.parentElement;
      if (parent && getComputedStyle(parent).cursor === 'pointer') return;
      if (el.closest(CANDIDATES) || el.querySelector(CANDIDATES)) return;
      el.setAttribute('tabindex', '0');
    });
  }

  var style = document.createElement('style');
  style.textContent =
    'html,body{overflow-x:hidden!important}' +
    '[data-tv-focus]{outline:3px solid #a3e635!important;outline-offset:2px!important;' +
    'box-shadow:0 0 0 6px rgba(163,230,53,.28),0 0 18px rgba(163,230,53,.55)!important}' +
    '.music-card [data-tv-focus]{outline:none!important;box-shadow:none!important}' +
    '.music-card[data-tv-lift]{outline:3px solid #a3e635;outline-offset:4px;border-radius:12px;' +
    'box-shadow:0 0 22px rgba(163,230,53,.45)}' +
    '[data-tv-lift=item]{transform:scale(1.04);z-index:5}' +
    '[data-tv-lift=row]{transform:scale(1.01)}' +
    // Tabs and pills sit in clipping containers, so their ring is drawn inside.
    'nav [data-tv-focus]{outline-offset:-3px!important}' +
    '[data-tv-lift]{scroll-margin:56px}' +
    '@media (prefers-reduced-motion:no-preference){[data-tv-lift]{transition:transform .12s ease-out}}' +
    '@media (prefers-reduced-motion:reduce){[data-tv-lift]{transform:none!important;transition:none!important}}';
  (document.head || document.documentElement).appendChild(style);

  var pending = 0;
  new MutationObserver(function () {
    if (pending) return;
    pending = setTimeout(function () { pending = 0; tag(); }, 400);
  }).observe(document.documentElement, { childList: true, subtree: true });
  tag();

  window.__aurralTv = { move: move, activate: activate, menu: menu, dismiss: dismiss, viewport: viewport };
})();
