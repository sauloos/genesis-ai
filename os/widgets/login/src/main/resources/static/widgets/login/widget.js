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

function renderForm(container, config, onOutcome, notice) {
  container.innerHTML = '';
  let mode = config.initialTab === 'signup' ? 'signup' : 'signin';

  const tabs = document.createElement('div');
  tabs.className = 'wl-tabs';
  const signinTab = document.createElement('button');
  signinTab.type = 'button'; signinTab.className = 'wl-tab' + (mode === 'signin' ? ' active' : ''); signinTab.textContent = 'Sign in';
  const signupTab = document.createElement('button');
  signupTab.type = 'button'; signupTab.className = 'wl-tab' + (mode === 'signup' ? ' active' : ''); signupTab.textContent = 'Create account';
  tabs.appendChild(signinTab); tabs.appendChild(signupTab);
  container.appendChild(tabs);

  const nameField = document.createElement('div');
  nameField.className = 'wl-field'; nameField.style.display = mode === 'signup' ? 'flex' : 'none';
  const nameLabel = document.createElement('label'); nameLabel.textContent = 'Name';
  const nameInput = document.createElement('input'); nameInput.type = 'text'; nameInput.placeholder = 'Your name';
  nameField.appendChild(nameLabel); nameField.appendChild(nameInput);
  container.appendChild(nameField);

  const emailField = document.createElement('div');
  emailField.className = 'wl-field';
  const emailLabel = document.createElement('label'); emailLabel.textContent = 'Email';
  const emailInput = document.createElement('input'); emailInput.type = 'email'; emailInput.placeholder = 'your@email.com';
  emailField.appendChild(emailLabel); emailField.appendChild(emailInput);
  container.appendChild(emailField);

  const passwordField = document.createElement('div');
  passwordField.className = 'wl-field';
  const passwordLabel = document.createElement('label'); passwordLabel.textContent = 'Password';
  const passwordInput = document.createElement('input'); passwordInput.type = 'password'; passwordInput.placeholder = 'Min 8 characters';
  passwordField.appendChild(passwordLabel); passwordField.appendChild(passwordInput);
  container.appendChild(passwordField);

  const forgotLink = document.createElement('button');
  forgotLink.type = 'button';
  forgotLink.className = 'wl-link';
  forgotLink.textContent = 'Forgot password?';
  forgotLink.style.display = mode === 'signin' && configBool(config.showForgotPassword, true) ? '' : 'none';
  forgotLink.onclick = () => renderForgot(container, config, onOutcome, emailInput.value.trim());
  container.appendChild(forgotLink);

  const errEl = document.createElement('div');
  errEl.className = 'wl-err';
  errEl.setAttribute('role', 'alert');
  container.appendChild(errEl);
  if (notice) {
    const noticeEl = document.createElement('div');
    noticeEl.className = 'wl-notice';
    noticeEl.setAttribute('role', 'status');
    noticeEl.textContent = notice;
    container.insertBefore(noticeEl, tabs.nextSibling);
  }

  const submitBtn = document.createElement('button');
  submitBtn.type = 'button';
  submitBtn.className = 'wl-submit-btn';
  submitBtn.textContent = mode === 'signup' ? 'Create account' : 'Sign in';
  container.appendChild(submitBtn);

  signinTab.onclick = () => {
    mode = 'signin';
    signinTab.classList.add('active'); signupTab.classList.remove('active');
    nameField.style.display = 'none';
    forgotLink.style.display = configBool(config.showForgotPassword, true) ? '' : 'none';
    submitBtn.textContent = 'Sign in';
    errEl.textContent = '';
  };
  signupTab.onclick = () => {
    mode = 'signup';
    signupTab.classList.add('active'); signinTab.classList.remove('active');
    nameField.style.display = 'flex';
    forgotLink.style.display = 'none';
    submitBtn.textContent = 'Create account';
    errEl.textContent = '';
  };

  submitBtn.onclick = async () => {
    errEl.textContent = '';
    const email = emailInput.value.trim();
    const password = passwordInput.value;
    const name = nameInput.value.trim();
    if (!email || !password) { errEl.textContent = 'Please fill in email and password.'; return; }
    if (mode === 'signup' && !name) { errEl.textContent = 'Please enter your name.'; return; }
    if (mode === 'signup' && password.length < 8) { errEl.textContent = 'Password must be at least 8 characters.'; return; }

    submitBtn.disabled = true;
    submitBtn.textContent = mode === 'signup' ? 'Creating account…' : 'Signing in…';
    try {
      const endpoint = mode === 'signup' ? '/api/auth/register' : '/api/auth/login';
      const res = await fetch(endpoint, {
        method: 'POST', headers: HEADERS, body: JSON.stringify({ email, name, password })
      });
      const body = await res.json();
      if (!res.ok || body.error) {
        errEl.textContent = body.error || 'Something went wrong. Please try again.';
        submitBtn.disabled = false;
        submitBtn.textContent = mode === 'signup' ? 'Create account' : 'Sign in';
        return;
      }
      onOutcome();
    } catch (e) {
      errEl.textContent = 'Something went wrong. Please try again.';
      submitBtn.disabled = false;
      submitBtn.textContent = mode === 'signup' ? 'Create account' : 'Sign in';
    }
  };

  if (configBool(config.googleEnabled, true) && window.__PF_GOOGLE_CLIENT_ID__) {
    const divider = document.createElement('div');
    divider.className = 'wl-divider';
    divider.textContent = 'or';
    container.appendChild(divider);

    const googleContainer = document.createElement('div');
    googleContainer.className = 'wl-google-btn';
    container.appendChild(googleContainer);

    loadGoogleScript().then(() => {
      window.google.accounts.id.initialize({
        client_id: window.__PF_GOOGLE_CLIENT_ID__,
        callback: (response) => handleGoogleCredential(response, errEl, onOutcome)
      });
      window.google.accounts.id.renderButton(googleContainer, { theme: 'outline', size: 'large', width: 280 });
    }).catch(() => { /* Google button simply doesn't render — email/password still works */ });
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
    if (res.ok) { onOutcome(); return; }
  } catch (e) { /* fall through to the form */ }
  renderForm(container, config, onOutcome);
}
