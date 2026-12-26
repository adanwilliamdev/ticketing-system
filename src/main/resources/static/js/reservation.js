(function () {
  'use strict';

  // Contagem regressiva a partir dos segundos restantes informados pelo servidor. O relógio do navegador só
  // mede o tempo decorrido, então um relógio adiantado ou atrasado não afeta o resultado.
  var countdown = document.getElementById('countdown');
  var value = document.getElementById('countdown-value');

  if (countdown && value) {
    var deadline = Date.now() + Number(countdown.getAttribute('data-remaining-seconds')) * 1000;

    var tick = function () {
      var remaining = Math.max(0, Math.ceil((deadline - Date.now()) / 1000));
      var minutes = Math.floor(remaining / 60);
      var seconds = remaining % 60;
      value.textContent = minutes + ':' + (seconds < 10 ? '0' : '') + seconds;
      if (remaining <= 60) countdown.classList.add('urgent');
      var extend = document.getElementById('extend-form');
      if (extend && remaining < Number(extend.getAttribute('data-show-below'))) extend.classList.remove('hidden');
      if (remaining <= 0) {
        clearInterval(timer);
        window.location.reload();
      }
    };

    var timer = setInterval(tick, 1000);
    tick();
  }

  // Enquanto o pagamento está em processamento, consulta o servidor e recarrega quando houver resposta.
  var pending = document.getElementById('payment-pending');
  if (pending) {
    var check = function () {
      fetch(pending.getAttribute('data-status-url'), { headers: { Accept: 'application/json' } })
        .then(function (response) {
          if (response.redirected) { window.location.reload(); return null; } // sessão expirou
          return response.ok ? response.json() : null;
        })
        .then(function (data) {
          if (data && data.pending === false) window.location.reload();
          else setTimeout(check, 5000);
        })
        .catch(function () { setTimeout(check, 5000); });
    };
    setTimeout(check, 5000);
  }

  // Evita envio duplo do pagamento; a chave de idempotência do formulário protege o servidor de qualquer forma.
  var form = document.getElementById('payment-form');
  var button = document.getElementById('pay-button');
  if (form && button) {
    form.addEventListener('submit', function () {
      button.disabled = true;
      button.textContent = 'Processando pagamento...';
    });
  }
})();
