/*
 * Сценарий отклика на странице вакансии hh.ru. Запускается из приложения через evaluateJavascript:
 *   hhApply(cfg, opts)  — cfg = assets/hh_selectors.json, opts = {mode, resumeHash, resumeTitle, letter,
 *                         letterRequired, relocation, clickedApply, timeoutMs}
 *   hhCheck(cfg)        — синхронная проверка состояния (для режима «один тап»), возвращает JSON-строку.
 * Результат hhApply отправляется в приложение через HhBridge.post(JSON).
 * Сценарий ничего не обходит: при капче, тесте, внешнем сайте или неизвестном экране он останавливается.
 */
(function () {
  if (window.__hhApplyInstalled) return;
  window.__hhApplyInstalled = true;

  var sleep = function (ms) { return new Promise(function (r) { setTimeout(r, ms); }); };

  function roots() {
    var r = [document];
    document.querySelectorAll('iframe').forEach(function (f) {
      try { if (f.contentDocument) r.push(f.contentDocument); } catch (e) { /* чужой фрейм */ }
    });
    return r;
  }

  function visible(el) {
    if (!el || !el.getBoundingClientRect) return false;
    var w = (el.ownerDocument && el.ownerDocument.defaultView) || window;
    var s = w.getComputedStyle(el);
    if (s.display === 'none' || s.visibility === 'hidden' || s.opacity === '0') return false;
    var b = el.getBoundingClientRect();
    return b.width > 0 && b.height > 0;
  }

  function find(sels) {
    var rs = roots();
    for (var i = 0; i < rs.length; i++) {
      for (var j = 0; j < (sels || []).length; j++) {
        var list;
        try { list = rs[i].querySelectorAll(sels[j]); } catch (e) { continue; }
        for (var k = 0; k < list.length; k++) if (visible(list[k])) return list[k];
      }
    }
    return null;
  }

  function findText(re, scope) {
    var rs = scope ? [scope] : roots();
    for (var i = 0; i < rs.length; i++) {
      var list = rs[i].querySelectorAll('button,a,[role="button"],label');
      for (var k = 0; k < list.length; k++) {
        var t = (list[k].innerText || '').trim();
        if (t.length < 60 && re.test(t) && visible(list[k])) return list[k];
      }
    }
    return null;
  }

  function rx(s) { return new RegExp(s || '$^', 'i'); }
  function text(el) { return (((el || document.body) && (el || document.body).innerText) || '').slice(0, 30000); }

  async function waitFor(sels, ms) {
    var end = Date.now() + ms;
    while (Date.now() < end) { var el = find(sels); if (el) return el; await sleep(250); }
    return null;
  }

  function dataQa() {
    var s = [];
    roots().forEach(function (r) {
      r.querySelectorAll('[data-qa]').forEach(function (el) {
        var q = el.getAttribute('data-qa');
        if (s.length < 60 && s.indexOf(q) < 0 && visible(el)) s.push(q);
      });
    });
    return s;
  }

  function setValue(el, v) {
    var w = (el.ownerDocument && el.ownerDocument.defaultView) || window;
    var proto = el.tagName === 'TEXTAREA' ? w.HTMLTextAreaElement.prototype : w.HTMLInputElement.prototype;
    var setter = Object.getOwnPropertyDescriptor(proto, 'value').set;
    el.focus();
    setter.call(el, v);
    el.dispatchEvent(new w.Event('input', { bubbles: true }));
    el.dispatchEvent(new w.Event('change', { bubbles: true }));
  }

  function onResponsePage() { return location.pathname.indexOf('/applicant/vacancy_response') === 0; }

  function isCaptcha(cfg) {
    return rx(cfg.captchaUrl).test(location.pathname) || !!find(cfg.captcha) || rx(cfg.captchaText).test(text());
  }

  function isLetterField(el, cfg) {
    return (cfg.letterField || []).some(function (s) { try { return el.matches(s); } catch (e) { return false; } });
  }

  /** Признаки теста/анкеты работодателя. Возвращает причину или null. */
  function testReason(cfg) {
    var el = find(cfg.test);
    if (el) return 'selector:' + (el.getAttribute('data-qa') || el.getAttribute('data-qa-popup-error-code') || '');
    if (/vrsurvey/i.test(location.href)) return 'survey-url';
    var err = find(['[data-qa-popup-error-code]']);
    if (err && /test/i.test(err.getAttribute('data-qa-popup-error-code') || '')) return 'error-code:' + err.getAttribute('data-qa-popup-error-code');
    var m = find(cfg.popup);
    var scope = m || (onResponsePage() ? document.body : null);
    if (scope && rx(cfg.testText).test(text(scope))) return 'text';
    if (onResponsePage()) {
      // Отдельная страница отклика с вопросами: поля ввода, кроме письма и выбора резюме.
      var q = Array.prototype.filter.call(
        document.querySelectorAll('textarea, input[type="radio"], input[type="checkbox"], input[type="text"]'),
        function (i) {
          var n = (i.getAttribute('name') || '').toLowerCase();
          return visible(i) && !isLetterField(i, cfg) && n.indexOf('resume') < 0 && n !== 'text';
        });
      if (q.length > 0) return 'questions:' + q.length;
    }
    return null;
  }

  function isSuccess(cfg) {
    if (find(cfg.success)) return true;
    var m = find(cfg.popup);
    return rx(cfg.successText).test(text(m || document.body));
  }

  function isAlready(cfg) {
    return !!find(cfg.already) || rx(cfg.alreadyText).test(text());
  }

  function closeModal(cfg) {
    var c = find(cfg.close);
    if (c) { c.click(); return; }
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }));
  }

  function selectResume(cfg, hash, title) {
    if (!hash && !title) return false;
    var rs = roots();
    for (var i = 0; i < rs.length; i++) {
      var r = hash ? rs[i].querySelector('input[type="radio"][value="' + hash + '"]') : null;
      if (r) { if (!r.checked) (r.closest('label') || r).click(); return true; }
    }
    if (title) {
      var box = find(cfg.resumeSelector) || find(cfg.popup);
      if (box) {
        var opts = box.querySelectorAll('label, [role="radio"], [role="option"], li, div');
        for (var k = 0; k < opts.length; k++) {
          var t = (opts[k].innerText || '').trim();
          if (t && t.length < 200 && t.indexOf(title) === 0 && visible(opts[k])) { opts[k].click(); return true; }
        }
      }
    }
    return false;
  }

  window.hhCheck = function (cfg) {
    var s = 'WAITING';
    if (isCaptcha(cfg)) s = 'CAPTCHA';
    else if (testReason(cfg)) s = 'SKIPPED_TEST';
    else if (isSuccess(cfg)) s = 'SENT';
    return JSON.stringify({ status: s, url: location.href });
  };

  window.hhApply = async function (cfg, o) {
    o = o || {};
    window.__hhAbort = false;
    var deadline = Date.now() + (o.timeoutMs || 45000);
    var clicked = !!o.clickedApply, submitted = false, letterFilled = false, resumeSelected = false, letterAfter = false;

    function done(status, extra) {
      var r = { status: status, url: location.href, letterFilled: letterFilled, resumeSelected: resumeSelected, dataQa: [] };
      if (status === 'UNKNOWN' || status === 'READY') r.dataQa = dataQa();
      for (var k in (extra || {})) r[k] = extra[k];
      try { HhBridge.post(JSON.stringify(r)); } catch (e) { /* нет моста */ }
      return r;
    }

    if (!/(^|\.)hh\.ru$/.test(location.hostname)) return done('EXTERNAL', { detail: location.hostname });

    while (Date.now() < deadline) {
      if (window.__hhAbort) return done('CANCELLED');
      if (isCaptcha(cfg)) return done('CAPTCHA');

      var tr = testReason(cfg);
      if (tr) { closeModal(cfg); return done('SKIPPED_TEST', { detail: tr }); }

      if (!clicked && isAlready(cfg)) return done('ALREADY_APPLIED');

      var ext = find(cfg.externalAlert);
      if (ext) { ext.click(); return done('EXTERNAL', { detail: 'отклик на сайте работодателя' }); }

      if (find(cfg.relocation)) {
        if (o.relocation === 'confirm') {
          var rb = find(cfg.relocationConfirm) || findText(rx(cfg.relocationConfirmText));
          if (rb) { rb.click(); await sleep(1200); continue; }
        }
        closeModal(cfg);
        return done('SKIPPED_RELOCATION');
      }

      if (clicked && isSuccess(cfg)) {
        // hh.ru может отправить отклик сразу по кнопке; тогда письмо прикладывается после отправки.
        if (o.letter && !letterFilled && !letterAfter) {
          var ab = find(cfg.attachLetterAfter);
          if (ab) {
            letterAfter = true;
            ab.click();
            var ta2 = await waitFor(cfg.letterField, 4000);
            if (ta2) {
              setValue(ta2, o.letter);
              letterFilled = true;
              if (o.mode === 'auto') {
                var ls = await waitFor(cfg.letterSubmit, 3000);
                if (ls) { await sleep(500); ls.click(); await sleep(1500); }
                return done('SENT', { detail: 'letter-after-send' });
              }
              return done('SENT', { detail: 'letter-filled-not-sent' });
            }
          }
        }
        return done('SENT');
      }

      var form = find(cfg.popup) || find(cfg.letterField) || find(cfg.submit);
      if (clicked && form) {
        if (!resumeSelected) resumeSelected = selectResume(cfg, o.resumeHash, o.resumeTitle);
        if (o.letter && !letterFilled) {
          var ta = find(cfg.letterField);
          if (!ta) {
            var tg = find(cfg.letterToggle) || findText(/сопроводительн/i, find(cfg.popup));
            if (tg) { tg.click(); ta = await waitFor(cfg.letterField, 3000); }
          }
          if (ta) { setValue(ta, o.letter); letterFilled = true; }
        }
        if (o.letterRequired && !letterFilled) return done('UNKNOWN', { detail: 'обязательное письмо: поле не найдено' });
        if (o.mode !== 'auto') return done('READY');
        if (!submitted) {
          var sb = find(cfg.submit);
          if (sb) { await sleep(700); sb.click(); submitted = true; await sleep(1500); continue; }
        } else {
          var err = find(cfg.errors);
          if (err) {
            var code = err.getAttribute('data-qa-popup-error-code') || '';
            if (/already/i.test(code)) return done('ALREADY_APPLIED', { detail: code });
            return done('UNKNOWN', { detail: 'ошибка: ' + (code || (err.innerText || '').slice(0, 200)) });
          }
        }
      }

      if (!clicked) {
        var b = find(cfg.applyButton);
        if (b) { b.click(); clicked = true; await sleep(1500); continue; }
      }
      await sleep(500);
    }
    return done('UNKNOWN', {
      detail: !clicked ? 'кнопка отклика не найдена' : (submitted ? 'нет подтверждения отправки' : 'окно отклика не распознано')
    });
  };
})();
