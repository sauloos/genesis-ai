const HEADERS = { 'Content-Type': 'application/json', 'X-Api-Key': 'genesis-ai-key' };

function configBool(value, defaultVal) {
  if (value === undefined || value === null || value === '') return defaultVal;
  return value === true || value === 'true';
}

let googleScriptPromise = null;
function loadGoogleScript() {
  if (googleScriptPromise) return googleScriptPromise;
  googleScriptPromise = new Promise((resolve, reject) => {
    if (window.google && window.google.accounts && window.google.accounts.id) { resolve(); return; }
    const s = document.createElement('script');
    s.src = 'https://accounts.google.com/gsi/client';
    s.async = true; s.defer = true;
    s.onload = () => resolve();
    s.onerror = () => reject(new Error('Failed to load Google Identity script'));
    document.head.appendChild(s);
  });
  return googleScriptPromise;
}

async function handleGoogleCredential(response, errEl, onOutcome) {
  try {
    const res = await fetch('/api/auth/google', {
      method: 'POST', headers: HEADERS, body: JSON.stringify({ idToken: response.credential })
    });
    const body = await res.json();
    if (!res.ok || body.error) {
      if (errEl) errEl.textContent = body.error || 'Google sign-in failed. Please try again.';
      return;
    }
    onOutcome();
  } catch (e) {
    if (errEl) errEl.textContent = 'Google sign-in failed. Please try again.';
  }
}

function safeUrl(u) {
  const v = typeof u === 'string' ? u.trim() : '';
  return /^(https?:\/\/|\/)/i.test(v) ? v : '';
}

function renderForm(container, config, onOutcome) {
  container.innerHTML = '';
  let mode = config.initialTab === 'signup' ? 'signup' : 'signin';
  // Ids are scoped to this mount, never document-wide.
  const uid = 'wl' + Math.random().toString(36).slice(2, 8);

  const el = (tag, cls, props) => {
    const n = document.createElement(tag);
    if (cls) n.classList.add(...cls.split(' '));
    return Object.assign(n, props || {});
  };

  const tabs = el('div', 'wl-tabs', { role: 'tablist' });
  const signinTab = el('button', 'wl-tab', { type: 'button', textContent: 'Sign in', role: 'tab' });
  const signupTab = el('button', 'wl-tab', { type: 'button', textContent: 'Create account', role: 'tab' });
  tabs.append(signinTab, signupTab);
  container.appendChild(tabs);

  const form = el('form', 'wl-form', { noValidate: true });
  container.appendChild(form);

  function field(key, labelText, inputProps) {
    const wrap = el('div', 'wl-field');
    const input = el('input', null, { id: `${uid}-${key}`, ...inputProps });
    const label = el('label', null, { htmlFor: input.id, textContent: labelText });
    wrap.append(label, input);
    form.appendChild(wrap);
    return { wrap, input };
  }
  const name = field('name', 'Name', { type: 'text', placeholder: 'Your name', autocomplete: 'name' });
  const email = field('email', 'Email', { type: 'email', placeholder: 'your@email.com', autocomplete: 'email', inputMode: 'email' });
  const password = field('password', 'Password', { type: 'password', placeholder: 'Min 8 characters' });

  const errEl = el('div', 'wl-err', { id: `${uid}-err`, role: 'alert' });
  errEl.setAttribute('aria-live', 'polite');
  form.appendChild(errEl);
  [name.input, email.input, password.input].forEach(i => i.setAttribute('aria-describedby', errEl.id));

  const submitBtn = el('button', 'wl-submit-btn', { type: 'submit' });
  form.appendChild(submitBtn);

  const termsUrl = safeUrl(config.termsUrl);
  const privacyUrl = safeUrl(config.privacyUrl);
  if (termsUrl || privacyUrl) {
    const legal = el('p', 'wl-legal');
    legal.append('By continuing you agree to the ');
    const link = (href, text) => el('a', null, { href, textContent: text, target: '_blank', rel: 'noopener noreferrer' });
    if (termsUrl) legal.append(link(termsUrl, 'Terms'));
    if (termsUrl && privacyUrl) legal.append(' and ');
    if (privacyUrl) legal.append(link(privacyUrl, 'Privacy Policy'));
    legal.append('.');
    container.appendChild(legal);
  }

  function applyMode() {
    const signup = mode === 'signup';
    signinTab.classList.toggle('active', !signup);
    signupTab.classList.toggle('active', signup);
    signinTab.setAttribute('aria-selected', String(!signup));
    signupTab.setAttribute('aria-selected', String(signup));
    name.wrap.hidden = !signup;
    password.input.autocomplete = signup ? 'new-password' : 'current-password';
    submitBtn.textContent = 'Continue';
    errEl.textContent = '';
  }
  signinTab.onclick = () => { mode = 'signin'; applyMode(); };
  signupTab.onclick = () => { mode = 'signup'; applyMode(); };
  applyMode();

  form.onsubmit = async (e) => {
    e.preventDefault();
    errEl.textContent = '';
    const emailVal = email.input.value.trim();
    const passwordVal = password.input.value;
    const nameVal = name.input.value.trim();
    if (!emailVal || !passwordVal) { errEl.textContent = 'Please fill in email and password.'; return; }
    if (mode === 'signup' && !nameVal) { errEl.textContent = 'Please enter your name.'; return; }
    if (mode === 'signup' && passwordVal.length < 8) { errEl.textContent = 'Password must be at least 8 characters.'; return; }

    submitBtn.disabled = true;
    submitBtn.textContent = mode === 'signup' ? 'Creating account…' : 'Signing in…';
    try {
      const endpoint = mode === 'signup' ? '/api/auth/register' : '/api/auth/login';
      const res = await fetch(endpoint, {
        method: 'POST', headers: HEADERS, body: JSON.stringify({ email: emailVal, name: nameVal, password: passwordVal })
      });
      const body = await res.json();
      if (!res.ok || body.error) {
        errEl.textContent = body.error || 'Something went wrong. Please try again.';
        submitBtn.disabled = false;
        submitBtn.textContent = 'Continue';
        return;
      }
      onOutcome();
    } catch (err) {
      errEl.textContent = 'Something went wrong. Please try again.';
      submitBtn.disabled = false;
      submitBtn.textContent = 'Continue';
    }
  };

  if (configBool(config.googleEnabled, true) && window.__PF_GOOGLE_CLIENT_ID__) {
    const divider = el('div', 'wl-divider', { textContent: 'or' });
    form.after(divider);
    const googleContainer = el('div', 'wl-google-btn');
    divider.after(googleContainer);

    loadGoogleScript().then(() => {
      window.google.accounts.id.initialize({
        client_id: window.__PF_GOOGLE_CLIENT_ID__,
        callback: (response) => handleGoogleCredential(response, errEl, onOutcome)
      });
      // Match the fields' width (Google allows 200-400) and the page's language.
      const width = Math.max(200, Math.min(400, Math.round(form.getBoundingClientRect().width) || 280));
      window.google.accounts.id.renderButton(googleContainer, {
        theme: 'outline', size: 'large', width, locale: document.documentElement.lang || navigator.language
      });
    }).catch(() => { /* Google button simply doesn't render — email/password still works */ });
  }
}

export async function mount(container, widget, ctx) {
  const config = widget.config || {};
  // Standalone /login and /register set redirectToNextParam so a successful sign-in/sign-up
  // honors the ?next= destination ClientAuthFilter attached, instead of advancing within
  // that single-page flow. Off by default so a login widget embedded mid-flow (e.g. Brand
  // Journey's "Sign in to see your brand") advances to the flow's own next page.
  const onOutcome = config.redirectToNextParam === true || config.redirectToNextParam === 'true'
    ? () => { window.location.href = new URLSearchParams(window.location.search).get('next') || '/'; }
    : () => (ctx.onOutcome || (() => {}))('next');
  if (ctx.requireCompletion) ctx.requireCompletion();
  // In simulate mode requireCompletion() does not block buttons, but complete() must
  // still be called here so the host's pending-set accounting stays correct and the
  // container's sim-blocks badge is cleared (the form is shown for visual inspection).
  if (ctx.simulate && ctx.complete) ctx.complete();

  try {
    const res = await fetch('/api/auth/me', { headers: HEADERS });
    if (res.ok && (await res.json().catch(() => ({}))).authenticated !== false) { onOutcome(); return; }
  } catch (e) { /* fall through to the form */ }
  renderForm(container, config, onOutcome);
}
