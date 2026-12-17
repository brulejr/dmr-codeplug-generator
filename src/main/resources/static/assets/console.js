/*
 * Copyright (c) 2026 Jon Brule (KC1ZDJ) <brulejr@gmail.com>
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */

/* The console's behaviour: theme, local times, notices, dialogs and the CSRF header. Ported
   from the homelab consoles (iot-pipeline, group-notify-manager) to htmx 4's events
   (ADR-0020). Everything else is htmx attributes in the pages. */
(function () {
  'use strict';

  // ---- theme ----

  document.addEventListener('click', function (event) {
    if (!event.target.closest('[data-theme-toggle]')) return;
    var next = document.documentElement.getAttribute('data-bs-theme') === 'dark' ? 'light' : 'dark';
    document.documentElement.setAttribute('data-bs-theme', next);
    try { localStorage.setItem('console-theme', next); } catch (e) { /* private window */ }
  });

  // ---- CSRF: every htmx request carries the token from the page's head ----

  document.addEventListener('htmx:config:request', function (event) {
    var header = document.querySelector('meta[name="csrf-header"]');
    var token = document.querySelector('meta[name="csrf-token"]');
    if (header && token) event.detail.ctx.request.headers[header.content] = token.content;
  });

  // ---- times, shown in the browser's own zone ----

  var relativeFormat = new Intl.RelativeTimeFormat(undefined, { numeric: 'auto' });

  function relative(date) {
    var seconds = (date.getTime() - Date.now()) / 1000;
    var abs = Math.abs(seconds);
    if (abs < 45) return relativeFormat.format(Math.round(seconds), 'second');
    if (abs < 2700) return relativeFormat.format(Math.round(seconds / 60), 'minute');
    if (abs < 64800) return relativeFormat.format(Math.round(seconds / 3600), 'hour');
    return relativeFormat.format(Math.round(seconds / 86400), 'day');
  }

  function formatTimes(root) {
    if (!root.querySelectorAll) return;
    root.querySelectorAll('time[datetime]').forEach(function (el) {
      var date = new Date(el.getAttribute('datetime'));
      if (isNaN(date.getTime())) return;
      el.title = date.toLocaleString();
      if (el.dataset.format === 'relative') {
        el.textContent = relative(date);
        el.classList.toggle('just-now', Date.now() - date.getTime() < 15000);
      } else {
        el.textContent = date.toLocaleString(undefined, { dateStyle: 'medium', timeStyle: 'short' });
      }
    });
  }

  setInterval(function () {
    document.querySelectorAll('time[data-format="relative"]').forEach(function (el) {
      var date = new Date(el.getAttribute('datetime'));
      if (isNaN(date.getTime())) return;
      el.textContent = relative(date);
      el.classList.toggle('just-now', Date.now() - date.getTime() < 15000);
    });
  }, 15000);

  // ---- notices ----

  function showToast(el) {
    if (el.dataset.shown) return;
    el.dataset.shown = 'true';
    el.addEventListener('hidden.bs.toast', function () { el.remove(); });
    var long = el.classList.contains('text-bg-danger') || el.classList.contains('text-bg-warning');
    bootstrap.Toast.getOrCreateInstance(el, { delay: long ? 9000 : 4000 }).show();
  }

  window.consoleToast = function (message, level) {
    var container = document.getElementById('toasts');
    if (!container) return;
    var toast = document.createElement('div');
    toast.className = 'toast align-items-center border-0 text-bg-' + (level || 'danger');
    toast.setAttribute('role', 'status');
    var row = document.createElement('div');
    row.className = 'd-flex';
    var body = document.createElement('div');
    body.className = 'toast-body';
    body.textContent = message;
    var close = document.createElement('button');
    close.type = 'button';
    close.className = 'btn-close btn-close-white me-2 m-auto';
    close.setAttribute('data-bs-dismiss', 'toast');
    close.setAttribute('aria-label', 'Close');
    row.append(body, close);
    toast.append(row);
    container.append(toast);
    showToast(toast);
  };

  new MutationObserver(function (mutations) {
    mutations.forEach(function (mutation) {
      mutation.addedNodes.forEach(function (node) {
        if (node.nodeType !== 1) return;
        if (node.classList.contains('toast')) showToast(node);
        node.querySelectorAll('.toast').forEach(showToast);
      });
    });
  }).observe(document.documentElement, { childList: true, subtree: true });

  // An error response is never swapped in (noSwap in the htmx-config meta); it is a notice.
  document.addEventListener('htmx:response:error', function (event) {
    var response = event.detail.ctx.response;
    if (response.headers.get('HX-Redirect')) return; // signed out: htmx goes to the login
    var status = response.status;
    var stale = status === 403 && response.headers.get('X-Dmr-Denied') === 'csrf';
    window.consoleToast(
      stale ? 'This page is out of date. Reload it and try again.'
        : status === 403 ? 'You may not do that.'
        : status === 404 ? 'It no longer exists, or is not yours to see.'
        : status === 413 ? 'That file is too large.'
        : 'The server could not do that (' + status + ').');
  });
  document.addEventListener('htmx:error', function () {
    window.consoleToast('The application is not answering. Is it running?');
  });

  // ---- dialogs ----

  // A dialog left open would otherwise survive a page change behind the new page.
  document.addEventListener('htmx:before:swap', function (event) {
    if (event.detail.ctx.target !== document.body) return;
    document.querySelectorAll('.modal.show').forEach(function (m) { bootstrap.Modal.getOrCreateInstance(m).hide(); });
    document.querySelectorAll('.modal-backdrop').forEach(function (b) { b.remove(); });
    document.body.classList.remove('modal-open');
    document.body.style.removeProperty('overflow');
    document.body.style.removeProperty('padding-right');
  });

  // hx-confirm asks in a dialog rather than the browser's own prompt.
  document.addEventListener('htmx:confirm', function (event) {
    var question = event.detail.ctx.confirm;
    if (!question) return;
    event.preventDefault();
    var dialog = document.getElementById('confirm');
    dialog.querySelector('.confirm-question').textContent = question;
    var ok = dialog.querySelector('[data-confirm-ok]');
    ok.textContent = event.detail.ctx.leaving ? 'Leave'
      : event.target.getAttribute('data-confirm-label') || 'Confirm';
    var modal = bootstrap.Modal.getOrCreateInstance(dialog);
    var answered = false;
    var confirmed = function () {
      answered = true;
      modal.hide();
      event.detail.issueRequest();
    };
    ok.addEventListener('click', confirmed, { once: true });
    dialog.addEventListener('hidden.bs.modal', function () {
      ok.removeEventListener('click', confirmed);
      if (!answered) event.detail.dropRequest();
    }, { once: true });
    modal.show();
  });

  // ---- unsaved changes (ADR-0048) ----
  // A form with data-save-bar tracks its fields: each [data-field] group holds controls carrying their saved value in
  // data-saved (or is marked data-dirty by the server, for a list changed by round trips). A changed group, its
  // [data-panel], the form, its save bar and the current tab are marked; [data-field-undo] puts one group back.
  // While a form is changed, leaving it by a link asks first, and closing the window through the browser's prompt.

  function controlValue(el) { return el.type === 'checkbox' || el.type === 'radio' ? String(el.checked) : el.value; }

  function groupChanged(group) {
    if (group.hasAttribute('data-dirty')) return true;
    return Array.prototype.some.call(group.querySelectorAll('[data-saved]'), function (el) {
      return controlValue(el) !== el.getAttribute('data-saved');
    });
  }

  function changedForm() { return document.querySelector('form[data-save-bar].is-dirty'); }

  function refreshTabs() {
    var changed = !!changedForm();
    document.querySelectorAll('.nav-link.active[data-tab]').forEach(function (el) { el.classList.toggle('is-dirty', changed); });
  }

  function refreshForm(form) {
    var count = 0;
    form.querySelectorAll('[data-field]').forEach(function (group) {
      var changed = groupChanged(group);
      group.classList.toggle('is-dirty', changed);
      if (changed) count++;
    });
    form.querySelectorAll('[data-panel]').forEach(function (panel) {
      panel.classList.toggle('is-dirty', !!panel.querySelector('[data-field].is-dirty'));
    });
    form.classList.toggle('is-dirty', count > 0);
    var label = form.querySelector('[data-save-bar-count]');
    if (label) label.textContent = count === 0 ? '' : count === 1 ? '1 unsaved change' : count + ' unsaved changes';
    if (count > 0) form.querySelectorAll('[data-save-bar-saved]').forEach(function (el) { el.remove(); });
    form.querySelectorAll('[data-save-bar-action]').forEach(function (el) {
      if (el.tagName === 'A') {
        el.classList.toggle('disabled', count === 0);
        el.setAttribute('aria-disabled', String(count === 0));
      } else {
        el.disabled = count === 0;
      }
    });
    refreshTabs();
  }

  function refreshForms(root) {
    if (!root.querySelectorAll) return;
    var forms = Array.prototype.slice.call(root.querySelectorAll('form[data-save-bar]'));
    if (root.matches && root.matches('form[data-save-bar]')) forms.push(root);
    forms.forEach(refreshForm);
  }

  ['input', 'change'].forEach(function (type) {
    document.addEventListener(type, function (event) {
      var form = event.target.closest && event.target.closest('form[data-save-bar]');
      if (form) refreshForm(form);
    });
  });

  document.addEventListener('click', function (event) {
    var undo = event.target.closest && event.target.closest('[data-field-undo]');
    if (!undo) return;
    var group = undo.closest('[data-field]');
    group.querySelectorAll('[data-saved]').forEach(function (el) {
      if (el.type === 'checkbox' || el.type === 'radio') el.checked = el.getAttribute('data-saved') === 'true';
      else el.value = el.getAttribute('data-saved');
    });
    refreshForm(group.closest('form'));
    var first = group.querySelector('[data-saved]');
    if (first) first.focus();
  });

  // Leaving a changed form asks first, through the confirm dialog below: a link from outside it (a tab, the sidebar,
  // another step's Edit), or any request from outside it whose answer would replace it (moving or removing a step or a
  // target). A request that already asks keeps its question, with a warning added.
  document.addEventListener('htmx:config:request', function (event) {
    var ctx = event.detail.ctx;
    var form = changedForm();
    var source = ctx.sourceElement;
    if (!form || !source || form.contains(source)) return;
    var replaces = ctx.target && ctx.target.contains && ctx.target.contains(form);
    if (!replaces && !source.matches('a[href]')) return;
    if (ctx.confirm) {
      ctx.confirm += ' Your unsaved changes will be lost.';
      return;
    }
    ctx.confirm = 'Leave without saving your changes?';
    ctx.leaving = true;
  });

  window.addEventListener('beforeunload', function (event) {
    if (!changedForm()) return;
    event.preventDefault();
    event.returnValue = '';
  });

  // ---- the page, and every piece of content htmx adds later ----

  // ---- folding cards (details[data-section]): each stays open or closed as left, for the
  // page, through the swaps that replace it ----

  function sectionKey(el) { return 'section:' + location.pathname + ':' + el.getAttribute('data-section'); }

  document.addEventListener('toggle', function (event) {
    var el = event.target;
    if (!el.matches || !el.matches('details[data-section]')) return;
    try { sessionStorage.setItem(sectionKey(el), el.open ? 'open' : 'closed'); } catch (e) { /* private window */ }
  }, true);

  // A control in a folding card's header acts without folding the card.
  document.addEventListener('click', function (event) {
    if (event.target.closest && event.target.closest('details[data-section] > summary button')) event.preventDefault();
  }, true);

  function restoreSections(root) {
    var sections = Array.prototype.slice.call(root.querySelectorAll('details[data-section]'));
    if (root.matches && root.matches('details[data-section]')) sections.push(root);
    sections.forEach(function (el) {
      var state = null;
      try { state = sessionStorage.getItem(sectionKey(el)); } catch (e) { /* private window */ }
      if (state) el.open = state === 'open';
    });
  }

  function prepare(root) {
    formatTimes(root);
    refreshForms(root);
    if (root.querySelectorAll) restoreSections(root);
    if (root.querySelectorAll) {
      root.querySelectorAll('[data-bs-toggle="tooltip"]').forEach(function (el) {
        bootstrap.Tooltip.getOrCreateInstance(el);
      });
    }
  }

  // Rows with data-href open like their link: a click anywhere on the row, except on a
  // control in it or while selecting text. Ctrl/Cmd-click opens a new tab, as on a link.
  document.addEventListener('click', function (event) {
    var row = event.target.closest && event.target.closest('tr[data-href]');
    if (!row || event.target.closest('a, button, input, select, textarea, label')) return;
    if (String(window.getSelection())) return;
    var href = row.getAttribute('data-href');
    if (event.ctrlKey || event.metaKey) {
      window.open(href, '_blank');
      return;
    }
    var link = row.querySelector('a[href="' + href + '"]');
    if (link) link.click(); else window.location.assign(href);
  });

  // htmx 4 may process the first page before this deferred script runs, so onLoad alone
  // would miss it: prepare the page here too.
  prepare(document);
  htmx.onLoad(prepare);
})();
