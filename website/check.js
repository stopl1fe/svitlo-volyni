const get = id => document.getElementById(id);
const file = get('file');
const result = get('result');
get('check').onclick = () => {file.value = ''; file.click()};
file.onchange = async () => {
 const apk = file.files[0];
 if (!apk) return;
 result.className = 'error';
 const mismatch = 'Файл відрізняється від версії 1.0. Не встановлюйте його. Завантажте APK за посиланням вище.';
 if (apk.size !== 112376) {result.textContent = mismatch; return}
 try {
  const bytes = new Uint8Array(await crypto.subtle.digest('SHA-256', await apk.arrayBuffer()));
  const hash = Array.from(bytes,b => b.toString(16).padStart(2,'0')).join('');
  const ok = hash === get('expected').textContent.trim();
  result.className = ok ? '' : 'error';
  result.textContent = ok ? 'SHA-256 збігається. Це файл релізу «Світло Волині» 1.0.' : mismatch;
 } catch {result.textContent = 'Браузер не зміг обчислити SHA-256. Звірте контрольну суму вручну.'}
};
