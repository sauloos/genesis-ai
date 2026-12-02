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

function renderForm(container, config, onOutcome, notice) {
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

  const forgotLink = el('button', 'wl-link', { type: 'button', textContent: 'Forgot password?' });
  forgotLink.onclick = () => renderForgot(container, config, onOutcome, email.input.value.trim());
  form.appendChild(forgotLink);

  if (notice) {
    const noticeEl = el('div', 'wl-notice', { role: 'status', textContent: notice });
    container.insertBefore(noticeEl, tabs.nextSibling);
  }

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
    forgotLink.hidden = signup || !configBool(config.showForgotPassword, true);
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
    }).catch(() => {
      // Blocked or offline: say so briefly and keep email sign-in working. Allow a retry on the next mount.
      googleScriptPromise = null;
      googleContainer.replaceChildren(el('p', 'wl-google-note', {
        textContent: 'Google sign-in is not available right now. Please use your email below.' }));
      googleContainer.setAttribute('role', 'status');
    });
  }
}

// A small standalone step: a real <form> with a label, a live alert region and one submit button.
function stepShell(container, title) {
  container.innerHTML = '';
  const form = document.createElement('form');
  form.className = 'wl-step';
  form.noValidate = true;
  const h = document.createElement('h2');
  h.className = 'wl-step-title';
  h.textContent = title;
  form.appendChild(h);
  container.appendChild(form);
  return form;
}

function stepField(form, labelText, type, autocomplete) {
  const field = document.createElement('div');
  field.className = 'wl-field';
  const label = document.createElement('label');
  const input = document.createElement('input');
  input.type = type;
  input.autocomplete = autocomplete;
  input.id = 'wl-' + Math.random().toString(36).slice(2, 9);
  label.htmlFor = input.id;
  label.textContent = labelText;
  field.appendChild(label); field.appendChild(input);
  form.appendChild(field);
  return input;
}

function stepAlert(form) {
  const el = document.createElement('div');
  el.className = 'wl-err';
  el.setAttribute('role', 'alert');
  form.appendChild(el);
  return el;
}

function stepButtons(form, submitText, backText, onBack) {
  const submit = document.createElement('button');
  submit.type = 'submit'; submit.className = 'wl-submit-btn'; submit.textContent = submitText;
  form.appendChild(submit);
  const back = document.createElement('button');
  back.type = 'button'; back.className = 'wl-link'; back.textContent = backText; back.onclick = onBack;
  form.appendChild(back);
  return submit;
}

function renderForgot(container, config, onOutcome, prefillEmail) {
  const form = stepShell(container, 'Reset your password');
  const email = stepField(form, 'Email', 'email', 'email');
  email.value = prefillEmail || '';
  const msg = document.createElement('div');
  msg.className = 'wl-notice'; msg.setAttribute('role', 'status');
  form.appendChild(msg);
  const err = stepAlert(form);
  const submit = stepButtons(form, 'Send reset link', 'Back to sign in', () => renderForm(container, config, onOutcome));
  form.onsubmit = async (ev) => {
    ev.preventDefault();
    err.textContent = ''; msg.textContent = '';
    if (!email.value.trim()) { err.textContent = 'Please enter your email.'; return; }
    submit.disabled = true;
    try {
      const res = await fetch('/api/auth/password-reset/request', {
        method: 'POST', headers: HEADERS, body: JSON.stringify({ email: email.value.trim() })
      });
      if (!res.ok) throw new Error('request failed');
      msg.textContent = "If an account exists for that email, we've sent a link. It expires in 30 minutes.";
    } catch (e) {
      err.textContent = 'Something went wrong. Please try again.';
    }
    submit.disabled = false;
  };
}

function renderReset(container, config, onOutcome, token) {
  const form = stepShell(container, 'Set a new password');
  const pw = stepField(form, 'New password', 'password', 'new-password');
  pw.placeholder = 'Min 8 characters';
  const confirm = stepField(form, 'Confirm new password', 'password', 'new-password');
  const err = stepAlert(form);
  const submit = stepButtons(form, 'Change password', 'Back to sign in', () => { clearResetParam(); renderForm(container, config, onOutcome); });
  form.onsubmit = async (ev) => {
    ev.preventDefault();
    err.textContent = '';
    if (pw.value.length < 8) { err.textContent = 'Password must be at least 8 characters.'; return; }
    if (pw.value !== confirm.value) { err.textContent = "The passwords don't match."; return; }
    submit.disabled = true;
    try {
      const res = await fetch('/api/auth/password-reset/confirm', {
        method: 'POST', headers: HEADERS, body: JSON.stringify({ token, password: pw.value })
      });
      const body = await res.json().catch(() => ({}));
      if (!res.ok || body.error) {
        err.textContent = body.error || 'Something went wrong. Please try again.';
        submit.disabled = false;
        return;
      }
      clearResetParam();
      renderForm(container, config, onOutcome, 'Password changed. Sign in with your new password.');
    } catch (e) {
      err.textContent = 'Something went wrong. Please try again.';
      submit.disabled = false;
    }
  };
}

function clearResetParam() {
  try {
    const url = new URL(window.location.href);
    url.searchParams.delete('reset');
    window.history.replaceState(null, '', url.pathname + (url.search || '') + url.hash);
  } catch (e) { /* ignore */ }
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

  const resetToken = new URLSearchParams(window.location.search).get('reset');
  if (resetToken) { renderReset(container, config, onOutcome, resetToken); return; }

  try {
    const res = await fetch('/api/auth/me', { headers: HEADERS });
    if (res.ok && (await res.json().catch(() => ({}))).authenticated !== false) { onOutcome(); return; }
  } catch (e) { /* fall through to the form */ }
  renderForm(container, config, onOutcome);
}
