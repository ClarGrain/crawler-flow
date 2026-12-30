(function () {
    'use strict';
    document.addEventListener('click', async function (event) {
        var button = event.target.closest('[data-alert-delivery],[data-alert-resend],[data-alert-resolve]');
        if (!button) return;
        button.disabled = true;
        try {
            var id = button.dataset.alertDelivery || button.dataset.alertResend || button.dataset.alertResolve;
            var url = '/alerts/records/';
            var options = {};
            if (button.dataset.alertDelivery) {
                url += 'delivery?id=' + encodeURIComponent(id);
            } else {
                var body = new URLSearchParams({id: id});
                if (button.dataset.alertResolve) {
                    var note = prompt('填写处理说明，恢复状态须经人工确认');
                    if (!note || !note.trim()) return;
                    body.set('note', note);
                } else if (!confirm('向此告警配置的通知地址重新发送？')) return;
                url += button.dataset.alertResolve ? 'resolve' : 'resend';
                options = {method: 'POST', body: body};
            }
            var response = await fetch(url, options);
            var result = await response.json();
            if (!response.ok || result.code !== 1) throw Error(result.message || '操作失败');
            if (button.dataset.alertDelivery) {
                var data = result.data || {};
                alert('投递次数 '+(data.attempts || 0)+'\n最近错误 '+(data.last_error || '无')+'\n下次重试 '+(data.next_retry || '无')+'\n处理说明 '+(data.process_note || '未填写'));
            } else {
                alert(button.dataset.alertResolve ? '已标记恢复' : '通知已进入投递队列');
                document.getElementById('gf-refresh').click();
            }
        } catch (error) {
            alert(error.message);
        } finally {
            button.disabled = false;
        }
    });
})();
