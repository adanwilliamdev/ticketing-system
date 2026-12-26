(function () {
  'use strict';

  var form = document.getElementById('seat-form');
  if (!form) return;

  var label = document.getElementById('selected-seat-label');
  var seatsUrl = form.getAttribute('data-seats-url');

  function selectedSeat() {
    var checked = form.querySelector('input[name="seatNumber"]:checked');
    return checked ? checked.value : '';
  }

  function updateLabel() {
    if (label) label.textContent = selectedSeat();
  }

  form.addEventListener('change', updateLabel);
  form.addEventListener('reset', function () { setTimeout(updateLabel, 0); });
  updateLabel();

  // Evita envio duplo do formulário de reserva.
  form.addEventListener('submit', function () {
    var button = form.querySelector('button[type="submit"]');
    if (button) { button.disabled = true; button.textContent = 'Reservando...'; }
  });

  // Mantém o mapa atualizado (a cada 15s), refletindo reservas e vendas de outras pessoas.
  function refresh() {
    if (!seatsUrl || document.hidden) return;
    fetch(seatsUrl, { headers: { Accept: 'application/json' } })
      .then(function (response) { return response.ok ? response.json() : null; })
      .then(function (unavailable) {
        if (!unavailable) return;
        // Quem não está na resposta está livre.
        form.querySelectorAll('input[data-seat]').forEach(function (input) {
          var status = unavailable[input.getAttribute('data-seat')] || 'AVAILABLE';
          var available = status === 'AVAILABLE';
          input.disabled = !available;
          if (!available && input.checked) input.checked = false;
          input.nextElementSibling.className = 'seat-face seat-' + status.toLowerCase();
        });
        updateLabel();
      })
      .catch(function () { /* mantém o estado atual até a próxima tentativa */ });
  }

  setInterval(refresh, 15000);
})();
