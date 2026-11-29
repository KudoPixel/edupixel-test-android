const format = new Intl.NumberFormat('fa-AF-u-nu-arabext', {maximumFractionDigits: 2});
const resultNames = {
  SUCCESSFUL: 'موفق', NEEDS_MORE_EFFORT: 'تلاش بیشتر', EXCUSED: 'معذرتی',
  ABSENT: 'غایب', PROMOTED: 'ارتقا صنف', CONDITIONAL: 'مشروط',
  REPEAT_CLASS: 'تکرار صنف', DEPRIVED: 'محروم', TRANSFERRED_OUT: 'سه‌پارچه'
};
const letterNames = {A: 'الف', B: 'ب', C: 'ج', D: 'د', E: 'هـ'};
const status = document.getElementById('overflowStatus');
const printButton = document.getElementById('printButton');
const sheet = document.getElementById('a5Page');

function number(value) {
  return value == null ? '' : format.format(value);
}

async function get(path) {
  const response = await fetch('/api/' + path);
  if (response.status === 401) location.replace('/login.html');
  if (!response.ok) throw new Error(response.status === 404 ? 'ثبت‌نام یا مشخصات آن یافت نشد.' : 'دریافت کارنامه با خطا روبه‌رو شد.');
  return response.json();
}

function appendRow(table, values, header = false, trailingSpan = 1) {
  const row = table.insertRow();
  values.forEach((value, index) => {
    const cell = document.createElement(header && index === 0 ? 'th' : 'td');
    if (cell.tagName === 'TH') cell.scope = 'row';
    if (index === values.length - 1) cell.colSpan = trailingSpan;
    cell.textContent = value ?? '';
    row.append(cell);
  });
}

function appendSubject(table, subject = {}) {
  appendRow(table, [subject.subject_name, number(subject.term1_score),
    number(subject.term2_score), number(subject.final_score)]);
}

function appendExtraSubjects(subjects, title) {
  for (let start = 0; start < subjects.length; start += 24) {
    const page = document.createElement('section');
    page.className = 'a5-page extra-page';
    const heading = document.createElement('div');
    heading.className = 'doc-title';
    heading.textContent = title + ' · ادامهٔ مضامین';
    const pane = document.createElement('div');
    pane.className = 'grades-pane';
    const table = document.querySelector('.grades-table').cloneNode(false);
    table.append(document.querySelector('.grades-table colgroup').cloneNode(true),
      document.querySelector('.grades-table thead').cloneNode(true));
    const body = table.createTBody();
    subjects.slice(start, start + 24).forEach(subject => appendSubject(body, subject));
    pane.append(table);
    page.append(heading, pane);
    document.body.append(page);
  }
}

let requiresReview = false;

function blockStalePrint(selector) {
  const notice = document.createElement('p');
  notice.id = 'printReviewNotice';
  notice.hidden = true;
  notice.textContent = 'این نتیجه نیازمند بررسی مجدد است. برای چاپ، نتیجه را در EduPixel دوباره قطعی کنید.';
  const style = document.createElement('style');
  style.textContent = '@media print { ' + selector + ' { display: none !important; } #printReviewNotice { display: block !important; } }';
  document.head.append(style);
  document.body.append(notice);
}

function checkOverflow() {
  if (requiresReview) {
    status.textContent = 'ورودی‌ها بعد از قطعی‌سازی تغییر کرده‌اند. برای چاپ رسمی، نتیجه را دوباره قطعی کنید.';
    status.classList.add('error');
    return;
  }
  if (sheet.hidden) return;
  const overflow = [...document.querySelectorAll('.a5-page')].some(
    page => page.scrollHeight > page.clientHeight + 1 || page.scrollWidth > page.clientWidth + 1
  );
  status.textContent = overflow ? 'محتوا از کادر A5 بیرون زده است.' : 'قالب A5 آمادهٔ چاپ است.';
  status.classList.toggle('error', overflow);
}

async function load() {
  const id = new URLSearchParams(location.search).get('enrollment_id');
  if (!/^[0-9]+$/.test(id ?? '')) throw new Error('شناسهٔ ثبت‌نام نامعتبر است.');
  const [result, enrollment, settings] = await Promise.all([
    get(`enrollments/${id}/result`), get(`enrollments/${id}`), get('school-settings')
  ]);
  document.getElementById('headerProvince').textContent = `ریاست معارف ${settings.province}`;
  document.getElementById('headerEducationOffice').textContent = `آمریت معارف ${settings.education_office}`;
  document.getElementById('headerSchoolName').textContent = settings.school_name;
  const [student, classroom] = await Promise.all([get(`students/${enrollment.student_id}`), get(`classes/${enrollment.class_id}`)]);
  const academicYear = await get(`academic-years/${classroom.academic_year_id}`);
  if (student.photo_path) {
    const photo = document.getElementById('studentPhoto');
    photo.addEventListener('load', () => { photo.hidden = false; }, {once: true});
    photo.src = student.photo_path;
  }
  const title = `اطلاعنامه صنف: ${classroom.name} · سال تعلیمی ${formatAcademicYear(academicYear.start_date, academicYear.end_date)}`;
  document.title = title;
  document.getElementById('transcriptTitle').textContent = title;
  document.querySelectorAll('[data-student]').forEach(field => {
    field.textContent = student[field.dataset.student] ?? '';
  });

  const annual = result.period === 'ANNUAL';
  document.querySelector('.sig-header').textContent = annual ? 'امتحان سالانه' : 'امتحان چهار و نیم ماه';
  const subjectRows = document.getElementById('subjectRows');
  result.subjects.slice(0, 24).forEach(subject => appendSubject(subjectRows, subject));
  while (subjectRows.rows.length < 24) appendSubject(subjectRows);
  appendExtraSubjects(result.subjects.slice(24), title);

  const summaries = [result.term_1, result.term_2, annual ? result.summary : null];
  const summaryRows = document.getElementById('summaryRows');
  appendRow(summaryRows, ['مجموعه', ...summaries.map(row => number(row?.total_score))], true);
  appendRow(summaryRows, ['اوسط نمرات', ...summaries.map(row => number(row?.average_score))], true);
  const term1 = summaries[0];
  const final = summaries[2];
  appendRow(summaryRows, ['نتیجه', resultNames[term1?.result_code], resultNames[final?.result_code]], true, 2);
  appendRow(summaryRows, ['درجه', letterNames[term1?.letter_grade_code], letterNames[final?.letter_grade_code]], true, 2);

  const attendance = document.getElementById('attendanceRows');
  for (const [key, label] of [['present', 'حاضر'], ['absent', 'غیر حاضر'], ['sick', 'مریض'], ['leave', 'رخصت']]) {
    const first = enrollment[`term1_${key}`];
    const second = annual ? enrollment[`term2_${key}`] : null;
    appendRow(attendance, [label, number(first), number(second),
      number(first != null && second != null ? first + second : null)], true);
  }
  sheet.hidden = false;
  requiresReview = result.term_1_needs_review || (annual && result.term_2_needs_review);
  printButton.disabled = requiresReview;
  if (requiresReview) blockStalePrint('.a5-page');
  checkOverflow();
}

printButton.addEventListener('click', async () => {
  if (requiresReview) return;
  await document.fonts.ready;
  await Promise.all([...sheet.querySelectorAll('img[src]')].map(img => img.decode().catch(() => {})));
  checkOverflow();
  window.print();
});
window.addEventListener('beforeprint', checkOverflow);
window.addEventListener('load', () => document.fonts.ready.then(checkOverflow));
load().catch(error => {
  status.textContent = error.message;
  status.classList.add('error');
});
