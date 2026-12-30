// The page of the window of Lazy Remote (docs/specs/SPEC-014-windows-window.md). It draws the view that the program
// sends with lazyRemote.render and tells the program what the user clicks. It decides nothing: a switch only moves, and
// a question only closes, when the next view says so.
'use strict';

(() => {
  const byID = (id) => document.getElementById(id);

  // The only way out of the page, and the only part that knows which web view shows it.
  function post(message) {
    if (window.chrome && window.chrome.webview) {
      window.chrome.webview.postMessage(message);
    } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers.external) {
      window.webkit.messageHandlers.external.postMessage(message);
    }
  }

  // send takes a command of the program, with the text, the new state or the number that goes with it.
  function send(command, value, on, n) {
    post(JSON.stringify({ command, value, on, n }));
  }

  // Writing only what changed keeps the selection of the user while the countdowns go by.
  function setText(node, text) {
    if (node.textContent !== text) node.textContent = text;
  }

  // The attribute, and not the property, also hides drawings.
  function show(node, visible) {
    node.toggleAttribute('hidden', !visible);
  }

  function showText(node, text) {
    setText(node, text || '');
    show(node, Boolean(text));
  }

  // sync keeps the children of list in step with items. It reuses the node of a key, so that the focus stays on it.
  function sync(list, template, items, keyOf, fill) {
    const unused = Array.from(list.children);
    const nodes = items.map((item) => {
      const key = keyOf(item);
      const found = unused.findIndex((node) => node.key === key);
      let node;
      if (found >= 0) {
        node = unused.splice(found, 1)[0];
      } else {
        node = byID(template).content.firstElementChild.cloneNode(true);
        node.key = key;
      }
      fill(node, item);
      return node;
    });
    unused.forEach((node) => node.remove());
    nodes.forEach((node, at) => {
      if (list.children[at] !== node) list.insertBefore(node, list.children[at] || null);
    });
  }

  // As drawn, the path in the warning about the list of phones may break right after its drive.
  function fillBanner(node, text) {
    const paragraph = node.querySelector('.banner-text');
    if (paragraph.textContent === text) return;
    const parts = text.split(/(?<=[A-Za-z]:)(?=\\)/);
    paragraph.textContent = parts.shift();
    parts.forEach((part) => paragraph.append(document.createElement('wbr'), part));
  }

  let drawn = '';

  // drawQR draws each run of black modules of a row as one rectangle, in units of modules.
  function drawQR(rows) {
    const matrix = rows.join();
    if (matrix === drawn) return;
    drawn = matrix;
    let path = '';
    rows.forEach((row, y) => {
      for (const run of row.matchAll(/1+/g)) path += `M${run.index} ${y}h${run[0].length}v1h-${run[0].length}z`;
    });
    byID('qr').setAttribute('viewBox', `0 0 ${rows.length} ${rows.length}`);
    byID('qr-path').setAttribute('d', path);
  }

  function renderWaiting(waiting) {
    const online = Boolean(waiting.qr);
    if (online) drawQR(waiting.qr);
    show(byID('qr'), online);
    show(byID('no-network'), !online);
    byID('qr-box').classList.toggle('offline', !online);

    showText(byID('pin'), waiting.pin);
    showText(byID('pin-note'), waiting.pinNote);
    show(byID('new-pin'), Boolean(waiting.pin));

    const addresses = waiting.addresses || [];
    sync(byID('addresses'), 'address-template', addresses, (address) => address.text, (node, address) => {
      const button = node.querySelector('.copy');
      setText(node.querySelector('.address-text'), address.text);
      setText(button, address.copied ? 'Copiado' : 'Copiar');
      button.setAttribute('aria-label', `${address.copied ? 'Copiado' : 'Copiar'} o endereço ${address.text}`);
    });
    show(byID('addresses'), addresses.length > 0);
    show(byID('no-address'), addresses.length === 0);

    byID('pin-every-session').setAttribute('aria-checked', String(waiting.pinEverySession));
    byID('start-with-windows').setAttribute('aria-checked', String(waiting.startWithWindows));
    byID('notify-connection').setAttribute('aria-checked', String(waiting.notifyConnection));
    byID('keep-awake').setAttribute('aria-checked', String(waiting.keepAwake));
    showText(byID('pin-every-session-note'), waiting.pinEverySessionNote);

    // A list that is not shown is null, and one with nobody is empty.
    const phones = waiting.phones || [];
    show(byID('phones'), Boolean(waiting.phones));
    show(byID('no-phones'), phones.length === 0);
    sync(byID('phone-list'), 'phone-template', phones, (phone) => phone.id, (node, phone) => {
      setText(node.querySelector('.phone-name'), phone.name);
      setText(node.querySelector('.phone-last-use'), phone.lastUse);
      node.querySelector('.remove').setAttribute('aria-label', `Remover ${phone.name}`);
    });
  }

  let sessionID = '';

  function renderSession(session) {
    sessionID = session.id;
    setText(byID('session-title'), session.title);
    setText(byID('session-detail'), session.detail);
    show(byID('end-and-remove'), session.listed);
    show(byID('listed-note'), session.listed);
  }

  // The question on screen, and what had the focus when it came, to give it back when it goes.
  let asked = null;
  let origin = null;

  function renderQuestion(question) {
    const dialog = byID('ask');
    const remove = Boolean(question) && question.kind === 'remove';
    const quit = Boolean(question) && question.kind === 'quit';
    if (remove) {
      setText(byID('ask-title'), question.title);
      setText(byID('ask-text'), question.text);
      setText(byID('ask-confirm'), question.confirm);
      if (!dialog.open) dialog.showModal();
    } else if (dialog.open) {
      dialog.close();
    }
    if (quit) {
      setText(byID('quit-title'), question.title);
      setText(byID('quit-text'), question.text);
      setText(byID('quit-confirm'), question.confirm);
    }
    show(byID('quit'), quit);
  }

  // canFocus tells whether a node can take the focus.
  function canFocus(node) {
    return Boolean(node) && node !== document.body && node.isConnected && !node.closest('[hidden], dialog:not([open])');
  }

  // giveFocus returns the focus to a node that had it. The button of a removed phone hands it to the next one.
  function giveFocus(node) {
    if (canFocus(node)) {
      node.focus({ preventScroll: true });
    } else if (node && !node.isConnected && node.classList.contains('remove')) {
      const next = byID('phone-list').querySelector('.remove') || byID('pin-every-session');
      if (canFocus(next)) next.focus({ preventScroll: true });
    }
  }

  // moveFocus puts the focus in a new question, on its "Cancelar", and gives it back when the question ends.
  function moveFocus(question, focused) {
    const id = question ? question.id : null;
    if (id === asked) {
      // The focus is lost when its node moves or goes away.
      if (document.activeElement !== focused) giveFocus(focused);
    } else if (id !== null) {
      if (asked === null) origin = focused;
      byID(question.kind === 'quit' ? 'quit-cancel' : 'ask-cancel').focus();
    } else {
      giveFocus(origin);
    }
    asked = id;
  }

  let rendered = false;
  let told = '';
  let fits = 0;

  // fit tells the program how tall is what is drawn, how wide the window was for that, and whether it is the one of a
  // session. It measures at once, as a hidden window draws no frame.
  function fit() {
    const root = document.documentElement;
    if (!rendered || !root.clientWidth) return;
    // Without the scroll bar, which the window won't have at this height: it narrows the text and makes it taller.
    root.classList.add('measuring');
    const height = Math.ceil(byID('app').getBoundingClientRect().height);
    root.classList.remove('measuring');
    const size = `${window.innerWidth}x${height}`;
    const compact = byID('waiting').hasAttribute('hidden');
    if (height && size + compact !== told) {
      told = size + compact;
      fits += 1; // messages may reach the program out of order
      send('fit', size, compact, fits);
    }
  }

  function render(view) {
    const focused = document.activeElement;
    sync(byID('banners'), 'banner-template', view.banners || [], (text) => text, fillBanner);
    if (view.waiting) renderWaiting(view.waiting);
    show(byID('waiting'), Boolean(view.waiting));
    if (view.session) renderSession(view.session);
    show(byID('session'), Boolean(view.session));
    renderQuestion(view.question);
    moveFocus(view.question, focused);
    rendered = true;
    fit();
  }

  byID('new-pin').addEventListener('click', () => send('new-pin'));
  document.querySelectorAll('.switch').forEach((button) => {
    button.addEventListener('click', () => {
      send(button.dataset.command, undefined, button.getAttribute('aria-checked') !== 'true');
    });
  });
  byID('addresses').addEventListener('click', (event) => {
    const button = event.target.closest('.copy');
    if (button) send('copy-address', button.closest('.address').key);
  });
  byID('phone-list').addEventListener('click', (event) => {
    const button = event.target.closest('.remove');
    if (button) send('ask-remove', button.closest('.phone').key);
  });
  byID('end-session').addEventListener('click', () => send('end-session', sessionID));
  byID('end-and-remove').addEventListener('click', () => send('end-and-remove', sessionID));
  ['ask-confirm', 'quit-confirm'].forEach((id) => byID(id).addEventListener('click', () => send('confirm', asked)));
  ['ask-cancel', 'quit-cancel'].forEach((id) => byID(id).addEventListener('click', () => send('cancel', asked)));

  document.addEventListener('keydown', (event) => {
    // A key held down must not go on to press what gets the focus next, such as a button that ends the session.
    if (event.key === 'Enter' && event.repeat) event.preventDefault();
    // Esc cancels a question. Stopping the key here also keeps the dialog from closing by itself.
    if (event.key === 'Escape' && asked !== null) {
      event.preventDefault();
      if (!event.repeat) send('cancel', asked);
    }
  });
  byID('ask').addEventListener('cancel', (event) => event.preventDefault());

  // Dropping a file or an address on the window does nothing.
  ['dragenter', 'dragover', 'drop'].forEach((type) => {
    document.addEventListener(type, (event) => {
      event.preventDefault();
      if (event.dataTransfer) event.dataTransfer.dropEffect = 'none';
    });
  });

  // A new size is always answered, even with the same height: the program ignores what was measured at another width.
  window.addEventListener('resize', () => {
    told = '';
    fit();
  });
  window.lazyRemote = { render };
  send('ready');
})();
