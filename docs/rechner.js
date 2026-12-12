'use strict';
// A plain, local worksheet. No storage, network requests or app calculation rules.
const names = ['Montag', 'Dienstag', 'Mittwoch', 'Donnerstag', 'Freitag', 'Samstag', 'Sonntag'];
const days = document.querySelector('#days');
const date = document.querySelector('#monday');
const printButton = document.querySelector('#print');
const rows = names.map(name => {
  const row = document.createElement('div');
  row.className = 'row';
  row.innerHTML = `<strong>${name.slice(0, 2)} <span></span></strong>
    <label><span>Von</span><input type="time" aria-label="${name} von" autocomplete="off"></label>
    <label><span>Bis</span><input type="time" aria-label="${name} bis" autocomplete="off"></label>
    <label><span>Pause (Min.)</span><input type="number" aria-label="${name} Pause in Minuten" inputmode="numeric" min="0" max="1439" placeholder="0" autocomplete="off"></label>
    <output aria-label="${name} Arbeitszeit"></output>`;
  days.append(row);
  return row;
});

function showWeek() {
  // UTC calendar arithmetic prevents daylight-saving changes from shifting dates.
  const d = date.valueAsDate;
  if (!d) {
    document.querySelector('#range').textContent = 'Datum wählen';
    rows.forEach(row => { row.querySelector('strong span').textContent = ''; });
    return;
  }
  d.setUTCDate(d.getUTCDate() - (d.getUTCDay() + 6) % 7);
  date.valueAsDate = d;
  const fmt = new Intl.DateTimeFormat('de-AT', {timeZone: 'UTC', day: '2-digit', month: '2-digit'});
  const start = fmt.format(d);
  for (const row of rows) {
    row.querySelector('strong span').textContent = fmt.format(d);
    d.setUTCDate(d.getUTCDate() + 1);
  }
  d.setUTCDate(d.getUTCDate() - 1);
  document.querySelector('#range').textContent = `${start} – ${fmt.format(d)}${d.getUTCFullYear()}`;
}

const duration = minutes => `${Math.floor(minutes / 60)} h ${String(minutes % 60).padStart(2, '0')} min`;
function calculate() {
  let total = 0, incomplete = !date.value, used = 0;
  for (const row of rows) {
    const inputs = [...row.querySelectorAll('input')];
    const [from, to, pause] = inputs;
    const result = row.querySelector('output');
    const span = (to.valueAsNumber - from.valueAsNumber) / 60000;
    const elapsed = span < 0 ? span + 1440 : span;
    const rest = Number(pause.value);
    let error = '';
    result.value = '–';
    if (inputs.some(input => !input.validity.valid)) error = 'Eingabe prüfen';
    else if (inputs.some(input => input.value)) {
      if (!from.value || !to.value) error = 'Zeit fehlt';
      else if (!elapsed) error = 'Gleiche Zeiten';
      else if (rest >= elapsed) error = 'Pause zu lang';
      else {
        total += elapsed - rest;
        used++;
        result.value = duration(elapsed - rest) + (span < 0 ? ' (+1 Tag)' : '');
      }
    }
    row.classList.toggle('invalid', Boolean(error));
    if (error) {
      incomplete = true;
      result.value = error;
    }
  }
  document.querySelector('#total').value = incomplete ? 'Eingaben prüfen' : duration(total);
  printButton.disabled = incomplete || !used;
}
const today = new Date();
date.valueAsDate = new Date(Date.UTC(today.getFullYear(), today.getMonth(), today.getDate()));
date.addEventListener('change', () => {
  showWeek();
  calculate();
});
days.addEventListener('input', calculate);
printButton.addEventListener('click', () => window.print());
document.querySelector('#clear').addEventListener('click', () => {
  if (days.querySelector('input:invalid') || [...days.querySelectorAll('input')].some(i => i.value)) {
    if (!window.confirm('Alle eingetragenen Zeiten leeren?')) return;
  }
  days.querySelectorAll('input').forEach(input => { input.value = ''; });
  calculate();
});
showWeek();
calculate();
document.querySelector('#week').hidden = false;
