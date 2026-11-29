let workspaceClass = '';
let workspaceTerm = 'TERM_1';
let renderedHash = '';

function workspaceKey(field) {
  return 'edupixel.workspace.' + account.username + '.' + field;
}

function initializeWorkspace() {
  const homeroom = cache.classes.filter(row => row.homeroom_teacher_id === account.teacher_id);
  const fixed = !account.is_admin && homeroom.length === 1 && cache.classes.length === 1;
  const previous = localStorage.getItem(workspaceKey('class'));
  workspaceClass = fixed ? String(homeroom[0].id)
    : cache.classes.some(row => String(row.id) === previous) ? previous
    : !account.is_admin && homeroom.length === 1 ? String(homeroom[0].id)
    : !account.is_admin && cache.classes.length === 1 ? String(cache.classes[0].id) : '';
  setWorkspaceTerm(localStorage.getItem(workspaceKey('term')) === 'TERM_2' ? 'TERM_2' : 'TERM_1');
}

function setWorkspaceTerm(term) {
  workspaceTerm = term;
  localStorage.setItem(workspaceKey('term'), term);
  const select = document.getElementById('workspaceTerm');
  if (select) select.value = term;
}

function renderWorkspaceBar() {
  const bar = document.getElementById('workspaceBar');
  const relevant = ['dashboard', 'grades', 'attendance', 'enrollments', 'print'].includes(currentSection);
  bar.hidden = !relevant || !cache.classes.length;
  if (bar.hidden) return;
  const selected = cache.classes.find(row => String(row.id) === workspaceClass);
  if (!selected) workspaceClass = '';
  const fixed = !account.is_admin && cache.classes.length === 1 && selected;
  bar.innerHTML = `
    ${fixed ? `<strong>${esc(selected.name)} · ${esc(selected.academic_year_name)}</strong>` : `
    <label>صنف و سال <select class="select" id="workspaceClass">
      <option value="">انتخاب صنف</option>
      ${cache.classes.map(row => `<option value="${row.id}" ${String(row.id) === workspaceClass ? 'selected' : ''}>
        ${esc(row.name)} · ${esc(row.academic_year_name)}</option>`).join('')}
    </select></label>`}
    ${gradeRoute()?.[2] ? '' : `<label>دوره <select class="select" id="workspaceTerm">${workspaceTermOptions()}</select></label>`}`;
  bar.querySelector('#workspaceClass')?.addEventListener('change', event => {
    if (!allowWorkspaceChange()) {
      event.target.value = workspaceClass;
      return;
    }
    workspaceClass = event.target.value;
    localStorage.setItem(workspaceKey('class'), workspaceClass);
    if (gradeRoute()?.[1] || resultEnrollmentId() || /^#attendance\/\d+$/.test(location.hash)) {
      history.replaceState(null, '', '#' + currentSection);
      renderLocation();
    } else renderView();
  });
  const term = bar.querySelector('#workspaceTerm');
  term?.addEventListener('change', () => {
    if (allowWorkspaceChange()) {
      setWorkspaceTerm(term.value);
      renderView();
    } else term.value = workspaceTerm;
  });
}

function workspaceTermOptions() {
  return Object.entries(TERM_LABELS).map(([term, name]) =>
    `<option value="${term}" ${term === workspaceTerm ? 'selected' : ''}>${esc(name)}</option>`).join('');
}

function renderPrintHub(area) {
  const classroom = cache.classes.find(row => String(row.id) === workspaceClass);
  if (!classroom) {
    area.innerHTML = '<p class="card empty-state">برای دیدن گزارش‌ها، صنف و سال را در فضای کاری انتخاب کنید.</p>';
    return;
  }
  const reports = Object.entries(PRINT_REPORTS).map(([key, report]) =>
    [report, SECTIONS.find(section => section.key === key).title, workspaceTerm]);
  if (String(classroom.grade_level) === '12') {
    reports.push(['grade12-statistics', 'خلاصه آماری نتایج تکی', 'TERM_2']);
    if (account.is_admin) reports.push(['grade12-statistics-all', 'خلاصه آماری نتایج همه', 'TERM_2']);
  }
  area.innerHTML = `<section class="card section-card print-hub">
    <h2>${esc(classroom.name)} · ${esc(classroom.academic_year_name)}</h2>
    ${reports.map(([report, title, term]) => {
      const query = new URLSearchParams({class_id: workspaceClass});
      if (report !== 'cover') query.set('term', term);
      return `<a class="btn btn-outline" target="_blank" rel="noopener" href="/reports/${report}.html?${query}">
        ${uiIcon('print')}${esc(title)}</a>`;
    }).join('')}
  </section>`;
}

function hasEntryChanges(form) {
  return [...form.querySelectorAll('[data-exception]')].some(box => box.checked !== box.defaultChecked) || [...form.querySelectorAll('input[data-entry], input.grade-input')].some(input =>
    input.value !== input.defaultValue || input.validity.badInput);
}

function allowWorkspaceChange() {
  const forms = [...document.querySelectorAll('.data-entry, .grade-form, .attendance-periods form')];
  if (forms.some(form => form.dataset.saving === 'true')) {
    showToast('ذخیره در جریان است.', false);
    return false;
  }
  return !forms.some(hasEntryChanges) || confirm('ورودی‌های ذخیره‌نشده کنار گذاشته شوند؟');
}

window.addEventListener('beforeunload', event => {
  if ([...document.querySelectorAll('.data-entry, .grade-form, .attendance-periods form')].some(hasEntryChanges)) {
    event.preventDefault();
    event.returnValue = '';
  }
});

function installEntryNavigation(form) {
  form.addEventListener('keydown', event => {
    const input = event.target;
    if (!input.matches('input[data-entry], input.grade-input') || event.altKey || event.ctrlKey || event.metaKey) return;
    if (!['Enter', 'ArrowUp', 'ArrowDown', 'ArrowLeft', 'ArrowRight'].includes(event.key)) return;
    event.preventDefault();
    const row = input.closest('tr');
    const tableRows = [...row.closest('tbody').rows];
    const cell = input.closest('td').cellIndex;
    let next;
    if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
      const step = event.key === 'ArrowLeft' ? 1 : -1;
      next = row.cells[cell + step]?.querySelector('input:enabled');
    } else {
      const step = event.key === 'ArrowUp' || (event.key === 'Enter' && event.shiftKey) ? -1 : 1;
      for (let index = row.sectionRowIndex + step; index >= 0 && index < tableRows.length; index += step) {
        next = tableRows[index].cells[cell]?.querySelector('input:enabled');
        if (next) break;
      }
    }
    next?.focus();
    next?.select();
  });
  form.addEventListener('keydown', event => {
    if ((event.ctrlKey || event.metaKey) && event.key.toLowerCase() === 's') {
      event.preventDefault();
      form.requestSubmit();
    }
  });
}

const attendanceFields = {present: 'حاضر', absent: 'غیرحاضر', sick: 'مریض', leave: 'رخصت'};

async function renderBulkEntry(area, type) {
  const grades = type === 'grades';
  const classroom = cache.classes.find(row => String(row.id) === workspaceClass);
  const title = grades ? 'ورود جمعی نمره بر اساس مضمون' : 'جدول جمعی حاضری';
  document.getElementById('pageTitle').textContent = title;
  const back = `<a class="btn btn-outline btn-sm" href="#${type}">بازگشت به فهرست</a>`;
  if (!classroom) {
    area.innerHTML = `<div class="card section-card">${back}<p>صنف و سال را از فضای کاری انتخاب کنید.</p></div>`;
    return;
  }
  const roster = cache.enrollments.filter(row => row.class_id === classroom.id);
  if (!roster.length) {
    area.innerHTML = `<div class="card section-card">${back}<p>برای این صنف شاگردی ثبت نشده است.</p></div>`;
    return;
  }
  const term = workspaceTerm;
  const annual = term === 'TERM_2';
  const prefix = annual ? 'term2' : 'term1';
  const expected = classroom[prefix + '_instructional_days'];
  const subjects = cache['class-subjects'].filter(row => row.class_id === classroom.id &&
    (account.is_admin || classroom.homeroom_teacher_id === account.teacher_id || row.teacher_id === account.teacher_id));
  const subjectKey = 'edupixel.subject.' + classroom.id;
  const selected = subjects.find(row => String(row.id) === sessionStorage.getItem(subjectKey)) ?? subjects[0];
  area.innerHTML = `<section class="card section-card bulk-page">
    <div class="actions">${back}
      ${grades && selected ? `<label>مضمون <select class="select" data-subject-picker>
        ${subjects.map(row => `<option value="${row.id}" ${row === selected ? 'selected' : ''}>${esc(row.subject_name)}</option>`).join('')}</select></label>` : ''}
    </div>
    <div class="bulk-body" aria-live="polite">در حال آماده‌سازی جدول…</div>
  </section>`;
  const body = area.querySelector('.bulk-body');
  const picker = area.querySelector('[data-subject-picker]');
  if (picker) picker.onchange = () => {
    if (!allowWorkspaceChange()) {
      picker.value = selected.id;
      return;
    }
    sessionStorage.setItem(subjectKey, picker.value);
    renderBulkEntry(area, type);
  };
  if (grades && !selected) {
    body.textContent = 'برای این صنف مضمون قابل ویرایش در دسترس نیست.';
    return;
  }
  try {
    const byTerm = new Map();
    const firstGrades = new Set();
    const annualGrades = new Set();
    if (grades) {
      const entries = await api('/api/grades?' + new URLSearchParams({class_id: classroom.id}));
      for (const entry of entries) {
        (entry.term === 'TERM_1' ? firstGrades : annualGrades).add(entry.enrollment_id);
        if (entry.class_subject_id === selected.id) byTerm.set(entry.enrollment_id + '/' + entry.term, entry.score);
      }
    }
    if (!body.isConnected) return;
    const fields = grades ? {score: annual ? 'نمره · عادی از ۶۰، استثنا از ۱۰۰' : 'نمره از ۴۰'} : attendanceFields;
    const max = grades ? (annual ? 60 : 40) : expected;
    body.innerHTML = `
      <p class="entry-help" id="bulkEntryHelp">Tab برای خانهٔ بعدی، Enter و کلیدهای جهت برای حرکت در جدول، Ctrl+S برای ذخیره.${grades ? '' : ' صفر را صریح وارد کنید. مجموع هر ردیف باید ' + numberFormat.format(expected) + ' روز باشد.'}</p>
      <form class="data-entry" novalidate>
        <div class="entry-scroll" tabindex="0" aria-label="${title}">
          <table aria-describedby="bulkEntryHelp">
            <thead><tr><th scope="col">شاگرد</th>${Object.values(fields).map(label => `<th scope="col">${label}</th>`).join('')}
              ${grades ? '' : '<th scope="col">جمع</th>'}<th scope="col">وضعیت</th></tr></thead>
            <tbody>${roster.map(row => {
              const name = enrolledStudentName(row);
              const exception = !!row[grades ? 'annual_exception' : prefix+'_attendance_exception'];
              const blocked = annual && (grades ? !exception && !byTerm.has(row.id + '/TERM_1') : row.term1_status === 'REGISTERED');
              const cells = Object.entries(fields).map(([key, label], index) => {
                const value = grades ? byTerm.get(row.id + '/' + term)
                  : ((row[prefix + '_attendance_mask'] & (1 << index)) || row[prefix + '_' + key] > 0)
                    ? row[prefix + '_' + key] : '';
                return `<td data-label="${label}"><input class="input" type="number" step="${grades ? 'any' : '1'}" min="0" ${exception ? grades ? 'max="100"' : '' : max == null ? '' : `max="${max}"`}
                  inputmode="${grades ? 'decimal' : 'numeric'}" data-entry name="${key}" aria-describedby="entry-status-${row.id}"
                  aria-label="${esc(label + ' · ' + name + ' · ' + row.asas_number)}" value="${esc(value ?? '')}" ${blocked ? 'disabled' : ''}></td>`;
              }).join('');
              return `<tr data-enrollment="${row.id}"><th scope="row">${esc(name)}<small>نمبر اساس ${esc(row.asas_number)}</small>
                ${!grades || annual ? `<label><input type="checkbox" role="switch" data-exception ${exception ? 'checked' : ''} ${grades && (firstGrades.has(row.id) || annualGrades.has(row.id)) || !grades && blocked ? 'disabled' : ''}> ${grades ? 'استثنا · از ۱۰۰' : 'استثنای جمع ایام'}</label>` : ''}</th>
                ${cells}${grades ? '' : '<td data-label="جمع" data-total></td>'}
                <td data-label="وضعیت" id="entry-status-${row.id}" data-row-status>${blocked ? (grades ? 'نمرهٔ چهارونیم‌ماهه لازم است.' : 'نتیجهٔ چهارونیم‌ماهه باید قطعی شود.') : '—'}</td></tr>`;
            }).join('')}</tbody>
          </table>
        </div>
        <div class="entry-footer"><button class="btn btn-primary" type="submit">ذخیرهٔ تغییرات</button>
          <span role="status" data-entry-status></span></div>
      </form>`;
    wireBulkEntry(body.querySelector('form'), {grades, expected, selected, term, picker});
  } catch (error) {
    if (body.isConnected) body.textContent = error.message;
  }
}

function wireBulkEntry(form, {grades, expected, selected, term, picker}) {
  installEntryNavigation(form);
  const status = form.querySelector('[data-entry-status]');
  const save = form.querySelector('button[type=submit]');
  const rows = [...form.querySelectorAll('tbody tr')];
  const updateTotal = row => {
    const total = row.querySelector('[data-total]');
    if (!total) return;
    const inputs = [...row.querySelectorAll('input[type=number]')];
    const sum = inputs.reduce((value, input) => value + Number(input.value), 0);
    total.textContent = inputs.every(input => input.value === '') ? '—' : numberFormat.format(sum);
    total.classList.toggle('entry-error', !row.querySelector('[data-exception]')?.checked && sum !== expected && inputs.some(input => input.value !== ''));
  };
  rows.forEach(updateTotal);
  form.addEventListener('input', event => {
    const row = event.target.closest('tr');
    if (!row) return;
    if (event.target.matches('[data-exception]')) {
      for (const input of row.querySelectorAll('input[type=number]')) {
        if (grades) input.disabled = !event.target.checked;
        if (event.target.checked && !grades || !grades && expected == null) input.removeAttribute('max');
        else input.max = grades ? event.target.checked ? 100 : 60 : expected;
      }
    }
    updateTotal(row);
    event.target.removeAttribute('aria-invalid');
    row.querySelector('[data-row-status]').textContent = hasEntryChanges(row) ? 'ویرایش شده' : '—';
  });

  form.addEventListener('submit', async event => {
    event.preventDefault();
    if (form.dataset.saving === 'true') return;
    const changed = rows.filter(hasEntryChanges);
    if (!changed.length) {
      status.textContent = 'تغییری برای ذخیره وجود ندارد.';
      return;
    }
    const valid = [];
    let firstInvalid;
    for (const row of changed) {
      const inputs = [...row.querySelectorAll('input[type=number]')];
      const invalid = inputs.find(input => !input.validity.valid || input.value === '');
      const mismatch = !grades && !row.querySelector('[data-exception]')?.checked && inputs.reduce((sum, input) => sum + Number(input.value), 0) !== expected;
      if (invalid || mismatch) {
        const target = invalid || inputs[0];
        target.setAttribute('aria-invalid', 'true');
        firstInvalid ??= target;
        row.querySelector('[data-row-status]').textContent = invalid ? 'مقدار معتبر وارد کنید.' : 'جمع روزها برابر ایام تعلیمی نیست.';
      } else valid.push(row);
    }
    if (!valid.length) {
      status.textContent = 'مقادیر مشخص‌شده را اصلاح کنید.';
      firstInvalid?.focus();
      return;
    }

    form.dataset.saving = 'true';
    save.disabled = true;
    if (picker) picker.disabled = true;
    const editableInputs = [...form.querySelectorAll('input:enabled')];
    const toggles = [...form.querySelectorAll('[data-exception]:enabled')];
    toggles.forEach(toggle => toggle.disabled = true);
    editableInputs.forEach(input => input.readOnly = true);
    let savedCount = 0;
    try {
      for (const [index, row] of valid.entries()) {
        status.textContent = `در حال ذخیرهٔ ${numberFormat.format(index + 1)} از ${numberFormat.format(valid.length)}…`;
        const id = Number(row.dataset.enrollment);
        const inputs = [...row.querySelectorAll('input[type=number]')];
        const values = Object.fromEntries(inputs.map(input => [input.name, input.valueAsNumber]));
        const feedback = row.querySelector('[data-row-status]');
        try {
          const saved = grades
            ? (await api('/api/grades/batch', {method: 'POST', body: JSON.stringify({enrollment_id: id, term, annual_exception: row.querySelector('[data-exception]')?.checked, scores: {[selected.id]: values.score}})})).enrollment
            : await api('/api/enrollments/' + id + '/attendance', {method: 'PATCH', body: JSON.stringify({term, exception: row.querySelector('[data-exception]').checked, ...values})});
          updateCachedEnrollment(saved);
          const toggle = row.querySelector('[data-exception]');
          if (toggle) {
            toggle.defaultChecked = toggle.checked;
            if (grades) toggle.disabled = true;
          }
          inputs.forEach(input => input.defaultValue = input.value);
          feedback.textContent = 'ذخیره شد';
          savedCount++;
        } catch (error) {
          feedback.textContent = error.message;
          firstInvalid ??= inputs[0];
        }
      }
    } finally {
      toggles.forEach(toggle => toggle.disabled = grades && toggle.defaultChecked);
      editableInputs.forEach(input => input.readOnly = false);
      save.disabled = false;
      if (picker) picker.disabled = false;
      form.dataset.saving = 'false';
    }
    status.textContent = `${numberFormat.format(savedCount)} ذخیره شد · ${numberFormat.format(changed.length - savedCount)} نیازمند اصلاح`;
    firstInvalid?.focus();
  });
}

async function loadResultReadiness() {
  const area = document.getElementById('resultReadiness');
  if (!area || !workspaceClass) return;
  const term = workspaceTerm;
  area.textContent = 'در حال بررسی آمادگی شاگردان…';
  try {
    const data = await api('/api/classes/' + workspaceClass + '/reports?term=' + term);
    if (!area.isConnected) return;
    const first = term === 'TERM_1';
    const prefix = first ? 'term1' : 'term2';
    const attention = [];
    const rowStatuses = new Map();
    let ready = 0;
    let finalized = 0;
    for (const row of data.enrollments) {
      const report = row.report;
      const summary = report.summary;
      const status = row[prefix + '_status'];
      const administrative = ['ABSENT', 'TRANSFERRED_OUT'].includes(status);
      if (administrative) {
        rowStatuses.set(row.id, 'وضعیت اداری');
        continue;
      }
      const needsReview = report.term_1_needs_review || (!first && report.term_2_needs_review);
      const problems = [];
      if (needsReview) problems.push('نیازمند بررسی مجدد');
      if (!first && row.term1_status === 'REGISTERED') problems.push('نتیجهٔ چهارونیم‌ماهه قطعی نشده');
      if (summary.subject_count === 0) problems.push('مضمونی تعریف نشده');
      else {
        const completed = report.subjects.filter(subject => (subject.term1_score != null || (!first && row.annual_exception)) && (first || subject.term2_score != null)).length;
        if (report.subjects.some(subject => subject[first ? 'term1_score' : 'term2_score'] != null) && completed < summary.subject_count) problems.push(`نمرات ${numberFormat.format(completed)} از ${numberFormat.format(summary.subject_count)}`);
      }
      for (const period of first ? ['term1'] : ['term1', 'term2']) {
        const label = period === 'term1' ? 'چهارونیم‌ماهه' : 'ترم دوم';
        const keys = Object.keys(attendanceFields);
        const complete = keys.every((key, index) => row[period + '_' + key] > 0 || (row[period + '_attendance_mask'] & (1 << index)));
        const days = data.classroom[period + '_instructional_days'];
        if (!complete) problems.push('حاضری ' + label + ' ناقص');
        if (!row[period+'_attendance_exception'] && days == null && period === 'term2') problems.push('ایام تعلیمی ترم دوم تعیین نشده');
        if (!row[period+'_attendance_exception'] && days != null && complete && keys.reduce((sum, key) => sum + row[period + '_' + key], 0) !== days) {
          problems.push('جمع حاضری ' + label + ' نیازمند اصلاح');
        }
      }
      if (problems.length) {
        attention.push({row, problems});
        rowStatuses.set(row.id, problems[0]);
      } else if (summary.result_code) {
        finalized++;
        rowStatuses.set(row.id, 'قطعی');
      } else {
        ready++;
        rowStatuses.set(row.id, 'آمادهٔ قطعی‌سازی');
      }
    }
    area.rowStatuses = rowStatuses;
    updateReadinessBadges();
    area.innerHTML = `<div class="copy-box">
      <span>${numberFormat.format(ready)} آمادهٔ قطعی‌سازی · ${numberFormat.format(finalized)} قطعی · ${numberFormat.format(attention.length)} نیازمند پیگیری</span>
      ${attention.length ? `<details><summary>نمایش شاگردان نیازمند پیگیری</summary><ul>${attention.map(({row, problems}) =>
        `<li>${esc(enrolledStudentName(row))} · نمبر اساس ${esc(row.asas_number)} · ${esc(problems.join('، '))}
          <a href="#grades/${row.id}/edit">نمرات</a> · <a href="#attendance/${row.id}">حاضری</a></li>`
      ).join('')}</ul></details>` : ''}
    </div>`;
  } catch (error) {
    if (area.isConnected) area.textContent = error.message;
  }
}

function updateReadinessBadges() {
  const statuses = document.getElementById('resultReadiness')?.rowStatuses;
  if (!statuses) return;
  for (const item of document.querySelectorAll('[data-readiness-for]')) {
    item.textContent = statuses.get(Number(item.dataset.readinessFor)) ?? '—';
  }
}

// Keep the select as the form value and dispatch its existing change handler.
function openChoicePanel(select) {
  if (select.disabled || select.multiple || select.size > 1 || document.querySelector('.choice-panel[open]')) return;
  const panel = document.createElement('dialog');
  panel.className = 'choice-panel';
  const title = select.getAttribute('aria-label') || select.labels?.[0]?.firstChild?.textContent?.trim() || 'انتخاب گزینه';
  panel.setAttribute('aria-label', title);
  panel.innerHTML = '<header><strong></strong><button type="button" aria-label="بستن">×</button></header><input type="search" class="input" aria-label="جستجوی گزینه" placeholder="جستجو…"><div class="choice-items"></div>';
  panel.querySelector('strong').textContent = title;
  const search = panel.querySelector('input');
  const list = panel.querySelector('.choice-items');
  const options = [...select.options];
  search.hidden = options.length < 7;
  function render() {
    list.replaceChildren();
    options.forEach((option,index) => {
      if (option.hidden || !option.text.includes(search.value.trim())) return;
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = option.text.trim();
      button.disabled = option.disabled;
      button.setAttribute('aria-pressed', String(select.selectedIndex === index));
      button.onclick = () => {
        panel.close();
        if (select.selectedIndex === index) return;
        select.selectedIndex = index;
        for (const type of ['input','change']) select.dispatchEvent(new Event(type,{bubbles:true}));
      };
      list.append(button);
    });
    if (!list.children.length) list.textContent = 'گزینه‌ای پیدا نشد.';
  }
  search.oninput = render;
  panel.querySelector('header button').onclick = () => panel.close();
  panel.addEventListener('keydown', event => {
    if (!['ArrowDown','ArrowUp','Home','End'].includes(event.key)) return;
    const buttons = [...list.querySelectorAll('button:enabled')];
    if (!buttons.length) return;
    event.preventDefault();
    const i = buttons.indexOf(document.activeElement);
    const target = event.key === 'Home' ? 0 : event.key === 'End' ? buttons.length-1
      : Math.max(0,Math.min(buttons.length-1,i+(event.key === 'ArrowDown' ? 1 : -1)));
    buttons[target].focus();
  });
  panel.onclose = () => { panel.remove(); if (select.isConnected) select.focus(); };
  document.body.append(panel);
  render();
  panel.showModal();
  (search.hidden ? list.querySelector('[aria-pressed=true]') || list.querySelector('button') : search)?.focus();
}
document.addEventListener('pointerdown', event => {
  const select = event.target.closest('select:not([multiple])');
  if (!select || select.disabled || select.size > 1 || event.button !== 0) return;
  event.preventDefault();
  openChoicePanel(select);
});
document.addEventListener('keydown', event => {
  if (event.target.matches('select:not([multiple])') && ['Enter',' ','ArrowDown','ArrowUp'].includes(event.key)) {
    event.preventDefault();
    openChoicePanel(event.target);
  }
});
