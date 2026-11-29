const loginForm = document.getElementById('loginForm');
const passwordForm = document.getElementById('passwordForm');
const feedback = document.getElementById('feedback');

async function request(endpoint, data) {
  const options = data === undefined ? {} : {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data)
  };
  const response = await fetch('/api/auth/' + endpoint, options);
  const result = await response.json();
  if (!response.ok) throw new Error(result.error);
  return result;
}

function showPasswordForm() {
  loginForm.hidden = true;
  passwordForm.hidden = false;
  document.getElementById('heading').textContent = 'تغییر رمز عبور';
  const current = passwordForm.elements.current_password;
  document.getElementById('firstLoginHint').hidden = !passwordRequired;
  document.getElementById('currentPasswordLabel').hidden = passwordRequired;
  current.disabled = passwordRequired;
  current.required = !passwordRequired;
  (passwordRequired ? passwordForm.elements.password : current).focus();
}

let passwordRequired;

function enter(profile) {
  passwordRequired = profile.must_change_password;
  if (profile.must_change_password || location.search === '?password') showPasswordForm();
  else location.replace('/');
}

function submit(form, action) {
  form.addEventListener('submit', async event => {
    event.preventDefault();
    feedback.textContent = '';
    const button = form.querySelector('button[type=submit]');
    button.disabled = true;
    try {
      await action(Object.fromEntries(new FormData(form)));
      form.reset();
    } catch (error) {
      feedback.textContent = error.message;
    } finally {
      button.disabled = false;
    }
  });
}

submit(loginForm, async data => enter(await request('login', data)));
submit(passwordForm, async data => {
  await request('password', data);
  location.replace('/');
});

document.getElementById('cancelChange').addEventListener('click', async () => {
  if (!passwordRequired) {
    location.replace('/');
    return;
  }
  try {
    await request('logout', {});
    location.replace('/login.html');
  } catch (error) {
    feedback.textContent = error.message;
  }
});

request('session').then(enter).catch(() => {});
