/*
 * Отклик на вакансию hh.ru теми же запросами, что отправляет сама страница hh.ru
 * (сверено с кодом сайта i.hh.ru/build, 2026-12-20):
 *   1) GET  /applicant/vacancy_response/popup?vacancyId=…&isTest=no&lux=true&withoutTest=no
 *      → JSON { type: need-login | no-resumes | test-required | reload | modal | quickResponse | alreadyApplied, … }
 *   2) POST /applicant/vacancy_response/popup (FormData, заголовок X-Xsrftoken из cookie _xsrf)
 *      → 200 при успехе, иначе JSON { error: test-required | letter-required | negotiations-limit-exceeded | … }
 *         или { type: need-login } / { hhcaptcha | recaptcha } при капче.
 * Запускается на любой странице hh.ru, где выполнен вход: cookie сессии и _xsrf берёт браузер.
 * Ничего не нажимает и от разметки страницы не зависит.
 * Результат: HhBridge.post(JSON { status, detail, http }).
 */
(function () {
  if (window.hhApplyDirect) return;

  function log(m) { try { HhBridge.log(String(m).slice(0, 3000)); } catch (e) { /* нет моста */ } }
  function postRaw(r) {
    log('итог ' + r.status + (r.detail ? ' — ' + r.detail : ''));
    try { HhBridge.post(JSON.stringify(r)); } catch (e) { /* нет моста */ }
    return r;
  }
  function post(r) { return postRaw(r); }
  function xsrf() {
    var m = document.cookie.match(/(?:^|;\s*)_xsrf=([^;]*)/);
    return m ? decodeURIComponent(m[1]) : '';
  }
  function parse(t) { try { return JSON.parse(t); } catch (e) { return null; } }
  function isCaptcha(j) { return !!j && typeof j === 'object' && ('hhcaptcha' in j || 'recaptcha' in j || 'captcha' in j); }
  /** Капча hh.ru (картинка с текстом) или чужая (recaptcha) — для второй окно приложения не подходит. */
  function captchaResult(j, http) {
    var h = j.hhcaptcha || {}, rc = j.recaptcha || {};
    return {
      status: 'CAPTCHA', http: http,
      captchaState: h.captchaState || rc.captchaState || '',
      captchaKind: j.hhcaptcha ? 'hh' : (j.recaptcha ? 'recaptcha' : 'other'),
      detail: h.captchaError || rc.captchaError ? 'неверный текст с картинки' : '',
    };
  }

  /**
   * Новая картинка капчи (как на сайте: POST /captcha?lang=RU → key, GET /captcha/picture?key=…).
   * Результат: { status: 'CAPTCHA_IMAGE', captchaKey, image: data:URL }.
   */
  window.hhCaptchaImage = async function () {
    try {
      var k = await fetch('/captcha?lang=RU', { method: 'POST', credentials: 'include', headers: { Accept: 'application/json', 'X-Xsrftoken': xsrf() } });
      var kj = parse(await k.text());
      if (!kj || !kj.key) return post({ status: 'UNKNOWN', detail: 'hh.ru не выдал капчу: HTTP ' + k.status });
      var img = await fetch('/captcha/picture?key=' + encodeURIComponent(kj.key), { credentials: 'include' });
      var blob = await img.blob();
      var url = await new Promise(function (res, rej) { var fr = new FileReader(); fr.onload = function () { res(fr.result); }; fr.onerror = rej; fr.readAsDataURL(blob); });
      log('картинка капчи: HTTP ' + img.status + ', ' + blob.size + ' байт');
      return post({ status: 'CAPTCHA_IMAGE', captchaKey: kj.key, image: url });
    } catch (e) {
      return post({ status: 'UNKNOWN', detail: 'картинка капчи: ' + e });
    }
  };

  /** Код ошибки hh.ru → статус приложения. */
  function byError(code, letter) {
    switch (code) {
      case 'test-required': return { status: 'SKIPPED_TEST', detail: 'нужен тест работодателя' };
      case 'letter-required': return letter
        ? { status: 'UNKNOWN', detail: 'hh.ru не принял письмо (letter-required)' }
        : { status: 'SKIPPED_LETTER', detail: 'нужно сопроводительное письмо' };
      case 'negotiations-limit-exceeded': return { status: 'LIMIT', detail: 'дневной лимит откликов hh.ru исчерпан' };
      case 'already-applied': case 'alreadyApplied': return { status: 'ALREADY_APPLIED', detail: code };
      case 'need-login': return { status: 'LOGIN', detail: code };
      case 'no-resumes': return { status: 'UNKNOWN', detail: 'на hh.ru нет подходящих резюме (no-resumes)' };
      case 'resume-incomplete': return { status: 'UNKNOWN', detail: 'резюме не заполнено до конца (resume-incomplete)' };
      default: return null;
    }
  }

  window.hhApplyDirect = async function (o) {
    var id = String(o.vacancyId);
    // Каждый итог помечаем вакансией: если ответ придёт с опозданием, приложение поймёт, к чему он.
    var post = function (r) { r.vacancyId = id; return postRaw(r); };
    try {
      if (!/(^|\.)hh\.ru$/.test(location.hostname)) return post({ status: 'UNKNOWN', detail: 'страница не hh.ru: ' + location.hostname });
      if (location.pathname.indexOf('/account/') === 0) return post({ status: 'LOGIN', detail: location.pathname });
      var token = xsrf();
      log('старт: вакансия ' + id + ', резюме ' + String(o.resumeHash || '').slice(0, 6) + '…, письмо ' + (o.letter ? o.letter.length + ' симв.' : 'нет') + ', _xsrf ' + (token ? 'есть' : 'НЕТ'));
      if (!o.resumeHash) return post({ status: 'UNKNOWN', detail: 'не выбрано резюме' });

      // 1) Проверка: тест, уже откликались, нужен вход, переезд.
      var q = '/applicant/vacancy_response/popup?vacancyId=' + encodeURIComponent(id) + '&isTest=no&lux=true&withoutTest=no';
      var g = await fetch(q, { credentials: 'include', headers: { Accept: 'application/json' } });
      var gt = await g.text();
      var gj = parse(gt);
      log('проверка: HTTP ' + g.status + ' type=' + (gj && gj.type) + (gj ? '' : ' (не JSON: ' + gt.slice(0, 200) + ')'));
      if (isCaptcha(gj)) return post(captchaResult(gj, g.status));
      if (gj && gj.type) {
        var pre = byError(gj.type, o.letter);
        if (pre) { pre.http = g.status; return post(pre); }
      }
      var flags = gj ? ['relocationWarning', 'countriesProfileVisibilityAgreement'].filter(function (k) { return gj[k] && gj[k].show; }) : [];
      if (flags.length && !o.relocationConfirm) return post({ status: 'SKIPPED_RELOCATION', detail: flags.join(', ') });

      // 2) Отклик.
      var fd = new FormData();
      var f = {
        vacancy_id: id,
        resume_hash: o.resumeHash,
        ignore_postponed: 'true',
        incomplete: 'false',
        mark_applicant_visible_in_vacancy_country: flags.indexOf('countriesProfileVisibilityAgreement') >= 0 ? 'true' : 'false',
        country_ids: '[]',
        letter: o.letter || '',
        lux: 'true',
        withoutTest: 'no',
        hhtmFromLabel: '',
        hhtmSourceLabel: '',
      };
      // Ответ пользователя на капчу — те же поля, что добавляет сайт (captchaKey, captchaText, captchaState).
      if (o.captcha) { f.captchaKey = o.captcha.key; f.captchaText = o.captcha.text; f.captchaState = o.captcha.state; log('отправляю с ответом на капчу'); }
      Object.keys(f).forEach(function (k) { fd.append(k, f[k]); });
      var r = await fetch('/applicant/vacancy_response/popup', {
        method: 'POST', body: fd, credentials: 'include',
        headers: { Accept: 'application/json', 'X-Xsrftoken': token },
      });
      var rt = await r.text();
      var rj = parse(rt);
      log('отклик: HTTP ' + r.status + ' ' + rt.slice(0, 400));
      if (isCaptcha(rj)) return post(captchaResult(rj, r.status));
      if (r.ok && !(rj && (rj.error || (rj.type && byError(rj.type, o.letter))))) {
        return post({ status: 'SENT', http: r.status, detail: rj && rj.topic_id ? 'topic ' + rj.topic_id : '' });
      }
      var code = rj ? (rj.error || rj.type || '') : '';
      var mapped = byError(code, o.letter);
      if (mapped) { mapped.http = r.status; return post(mapped); }
      return post({ status: 'UNKNOWN', http: r.status, detail: 'HTTP ' + r.status + (code ? ' ' + code : '') + ': ' + rt.slice(0, 200) });
    } catch (e) {
      return post({ status: 'UNKNOWN', detail: 'js error: ' + e });
    }
  };
})();
