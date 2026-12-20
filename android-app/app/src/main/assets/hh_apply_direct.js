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
  function post(r) {
    log('итог ' + r.status + (r.detail ? ' — ' + r.detail : ''));
    try { HhBridge.post(JSON.stringify(r)); } catch (e) { /* нет моста */ }
    return r;
  }
  function xsrf() {
    var m = document.cookie.match(/(?:^|;\s*)_xsrf=([^;]*)/);
    return m ? decodeURIComponent(m[1]) : '';
  }
  function parse(t) { try { return JSON.parse(t); } catch (e) { return null; } }
  function isCaptcha(j) { return !!j && typeof j === 'object' && ('hhcaptcha' in j || 'recaptcha' in j || 'captcha' in j); }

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
    try {
      if (!/(^|\.)hh\.ru$/.test(location.hostname)) return post({ status: 'UNKNOWN', detail: 'страница не hh.ru: ' + location.hostname });
      if (location.pathname.indexOf('/account/') === 0) return post({ status: 'LOGIN', detail: location.pathname });
      var id = String(o.vacancyId);
      var token = xsrf();
      log('старт: вакансия ' + id + ', резюме ' + String(o.resumeHash || '').slice(0, 6) + '…, письмо ' + (o.letter ? o.letter.length + ' симв.' : 'нет') + ', _xsrf ' + (token ? 'есть' : 'НЕТ'));
      if (!o.resumeHash) return post({ status: 'UNKNOWN', detail: 'не выбрано резюме' });

      // 1) Проверка: тест, уже откликались, нужен вход, переезд.
      var q = '/applicant/vacancy_response/popup?vacancyId=' + encodeURIComponent(id) + '&isTest=no&lux=true&withoutTest=no';
      var g = await fetch(q, { credentials: 'include', headers: { Accept: 'application/json' } });
      var gt = await g.text();
      var gj = parse(gt);
      log('проверка: HTTP ' + g.status + ' type=' + (gj && gj.type) + (gj ? '' : ' (не JSON: ' + gt.slice(0, 200) + ')'));
      if (isCaptcha(gj)) return post({ status: 'CAPTCHA', http: g.status });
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
      Object.keys(f).forEach(function (k) { fd.append(k, f[k]); });
      var r = await fetch('/applicant/vacancy_response/popup', {
        method: 'POST', body: fd, credentials: 'include',
        headers: { Accept: 'application/json', 'X-Xsrftoken': token },
      });
      var rt = await r.text();
      var rj = parse(rt);
      log('отклик: HTTP ' + r.status + ' ' + rt.slice(0, 400));
      if (isCaptcha(rj)) return post({ status: 'CAPTCHA', http: r.status });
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
