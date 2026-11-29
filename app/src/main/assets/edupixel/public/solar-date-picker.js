(() => {
  const dayMs = 86_400_000;
  const calendar = new Intl.DateTimeFormat('fa-AF-u-ca-persian-nu-latn', {
    timeZone: 'UTC', year: 'numeric', month: 'numeric', day: 'numeric'
  });
  const today = new Intl.DateTimeFormat('fa-AF-u-ca-persian-nu-latn', {
    timeZone: 'Asia/Kabul', year: 'numeric', month: 'numeric', day: 'numeric'
  });
  const digits = new Intl.NumberFormat('fa-AF-u-nu-arabext', {useGrouping: false});
  const months = ['حمل', 'ثور', 'جوزا', 'سرطان', 'اسد', 'سنبله',
    'میزان', 'عقرب', 'قوس', 'جدی', 'دلو', 'حوت'];

  function parts(date, formatter = calendar) {
    return Object.fromEntries(formatter.formatToParts(date)
      .filter(part => ['year', 'month', 'day'].includes(part.type))
      .map(part => [part.type, Number(part.value)]));
  }

  function utcDate(value) {
    if (typeof value !== 'string' || !/^(?!0000)[0-9]{4}-[0-9]{2}-[0-9]{2}$/.test(value)) return null;
    const date = new Date(value + 'T00:00:00Z');
    return !isNaN(date) && date.toISOString().slice(0, 10) === value ? date : null;
  }

  function solarDay(year, month, day) {
    let low = Date.UTC(year + 621, 2, 15) / dayMs;
    let high = low + 381;
    const target = year * 10000 + month * 100 + day;
    while (low <= high) {
      const middle = Math.floor((low + high) / 2);
      const date = new Date(middle * dayMs);
      const p = parts(date);
      const key = p.year * 10000 + p.month * 100 + p.day;
      if (key === target) return date;
      if (key < target) low = middle + 1;
      else high = middle - 1;
    }
    return null;
  }

  function formatSolar(date) {
    const {year, month, day} = parts(date);
    return `${digits.format(day)} ${months[month - 1]} ${digits.format(year)}`;
  }

  const dialog = document.createElement('dialog');
  dialog.className = 'solar-dialog';
  dialog.setAttribute('aria-labelledby', 'solar-title');
  dialog.innerHTML = `
    <div class="modal-head"><strong id="solar-title">انتخاب تاریخ شمسی</strong>
      <button type="button" class="btn btn-outline btn-sm" data-close aria-label="بستن"><svg class="ui-icon" aria-hidden="true" focusable="false"><use href="/icons/hugeicons.svg#close"></use></svg></button>
    </div>
    <div class="solar-content">
      <div class="solar-controls">
        <button type="button" class="btn btn-outline btn-sm" data-prev aria-label="ماه پیش"><svg class="ui-icon" aria-hidden="true" focusable="false"><use href="/icons/hugeicons.svg#back"></use></svg></button>
        <select class="select" aria-label="ماه شمسی">${months.map((name, index) => `<option value="${index+1}">${name}</option>`).join('')}</select>
        <input class="input" type="text" inputmode="numeric" maxlength="4" aria-label="سال شمسی" />
        <button type="button" class="btn btn-outline btn-sm" data-next aria-label="ماه بعد"><svg class="ui-icon" aria-hidden="true" focusable="false"><use href="/icons/hugeicons.svg#next"></use></svg></button>
      </div>
      <div class="solar-grid" aria-label="روزهای ماه"></div>
      <p class="solar-hint" role="status"></p>
      <button type="button" class="btn btn-outline btn-sm" data-clear>پاک‌کردن تاریخ</button>
    </div>`;
  document.body.append(dialog);

  const yearInput = dialog.querySelector('input');
  const monthInput = dialog.querySelector('select');
  const grid = dialog.querySelector('.solar-grid');
  const hint = dialog.querySelector('.solar-hint');
  const clear = dialog.querySelector('[data-clear]');
  let activeInput;
  let activeButton;
  let selected;

  function render() {
    const year = Number(yearInput.value.replace(/[۰-۹٠-٩]/g, digit => String(digit.charCodeAt(0) & 15)));
    const month = Number(monthInput.value);
    grid.replaceChildren();
    if (!Number.isInteger(year) || year < 1200 || year > 1599) {
      hint.textContent = 'سال شمسی را در بازهٔ ۱۲۰۰ تا ۱۵۹۹ وارد کنید.';
      return;
    }
    hint.textContent = '';
    for (const name of ['ش', 'ی', 'د', 'س', 'چ', 'پ', 'ج']) {
      const label = document.createElement('span');
      label.textContent = name;
      grid.append(label);
    }
    const first = solarDay(year, month, 1);
    const next = solarDay(month === 12 ? year + 1 : year, month === 12 ? 1 : month + 1, 1);
    for (let i = 0; i < (first.getUTCDay() + 1) % 7; i++) grid.append(document.createElement('span'));
    for (let day = 1; day <= (next - first) / dayMs; day++) {
      const date = new Date(+first + (day - 1) * dayMs);
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'btn btn-sm ' + (+date === +selected ? 'btn-primary' : 'btn-outline');
      button.textContent = digits.format(day);
      button.setAttribute('aria-label', formatSolar(date));
      if (+date === +selected) button.setAttribute('aria-pressed', 'true');
      button.addEventListener('click', () => commit(date));
      grid.append(button);
    }
  }

  function commit(date) {
    activeInput.value = date ? date.toISOString().slice(0, 10) : '';
    activeButton.textContent = date ? formatSolar(date) : 'انتخاب تاریخ';
    dialog.close();
  }

  function moveMonth(offset) {
    const year = Number(yearInput.value.replace(/[۰-۹٠-٩]/g, digit => String(digit.charCodeAt(0) & 15)));
    if (!Number.isInteger(year) || year < 1200 || year > 1599) return;
    const position = year * 12 + Number(monthInput.value) - 1 + offset;
    const nextYear = Math.floor(position / 12);
    if (nextYear < 1200 || nextYear > 1599) return;
    yearInput.value = String(nextYear);
    monthInput.value = String(position % 12 + 1);
    render();
  }

  yearInput.addEventListener('input', render);
  monthInput.addEventListener('change', render);
  dialog.querySelector('[data-prev]').addEventListener('click', () => moveMonth(-1));
  dialog.querySelector('[data-next]').addEventListener('click', () => moveMonth(1));
  dialog.querySelector('[data-close]').addEventListener('click', () => dialog.close());
  clear.addEventListener('click', () => commit(null));

  window.solarDatePicker = {
    display(value) {
      const date = utcDate(value);
      return date ? formatSolar(date) : value;
    },
    open(button) {
      activeButton = button;
      activeInput = button.previousElementSibling;
      selected = utcDate(activeInput.value);
      const current = selected ? parts(selected) : parts(new Date(), today);
      yearInput.value = String(current.year);
      monthInput.value = String(current.month);
      clear.hidden = button.dataset.required === 'true';
      render();
      dialog.showModal();
    }
  };
})();
