(function () {
  var style = getComputedStyle(document.documentElement);
  var accent = style.getPropertyValue('--accent').trim();
  var accent2 = style.getPropertyValue('--accent2').trim();
  var ink = style.getPropertyValue('--ink').trim();
  var muted = style.getPropertyValue('--muted').trim();
  var rule = style.getPropertyValue('--rule').trim();
  var bg2 = style.getPropertyValue('--bg2').trim();

  if (window.mermaid) {
    mermaid.initialize({ startOnLoad: true, theme: 'neutral', securityLevel: 'loose' });
  }

  var baseText = { color: ink };
  var axisLabel = { color: muted };

  // --- Chart 1: 九大业务域场景数量分布 ---
  var c1 = echarts.init(document.getElementById('chart-category'), null, { renderer: 'svg' });
  c1.setOption({
    animation: false,
    grid: { left: 50, right: 30, top: 30, bottom: 70 },
    tooltip: {
      trigger: 'axis', appendToBody: true,
      formatter: function (ps) {
        var p = ps[0];
        return p.name + '<br/>场景数：' + p.value + ' 个';
      }
    },
    xAxis: {
      type: 'category',
      data: ['通知消息中枢', '记录归集总结', '合同用印留痕', '文档写作审校', '会议全流程', '任务督办', '知识库问答', '人事行政合规', '客户服务舆情'],
      axisLabel: Object.assign({ interval: 0, rotate: 32, fontSize: 11 }, axisLabel),
      axisLine: { lineStyle: { color: rule } },
      axisTick: { alignWithLabel: true }
    },
    yAxis: {
      type: 'value', name: '场景数（个）',
      nameTextStyle: { color: muted },
      minInterval: 1,
      axisLabel: axisLabel,
      splitLine: { lineStyle: { color: rule } }
    },
    series: [{
      type: 'bar',
      data: [6, 6, 8, 8, 8, 5, 5, 6, 5],
      barWidth: '52%',
      itemStyle: {
        color: function (p) {
          return (p.dataIndex === 2 || p.dataIndex === 3 || p.dataIndex === 4) ? accent : accent2;
        },
        borderRadius: [5, 5, 0, 0]
      },
      label: { show: true, position: 'top', color: ink, fontWeight: 'bold' }
    }]
  });
  window.addEventListener('resize', function () { c1.resize(); });

  // --- Chart 2: 优先级分布 ---
  var c2 = echarts.init(document.getElementById('chart-priority'), null, { renderer: 'svg' });
  c2.setOption({
    animation: false,
    tooltip: {
      trigger: 'item', appendToBody: true,
      formatter: function (p) { return p.name + '：' + p.value + ' 条（' + p.percent + '%）'; }
    },
    legend: { bottom: 0, textStyle: { color: ink }, icon: 'roundRect' },
    series: [{
      type: 'pie',
      radius: ['46%', '72%'],
      center: ['50%', '44%'],
      avoidLabelOverlap: true,
      itemStyle: { borderColor: bg2, borderWidth: 2 },
      label: { formatter: '{b}\n{c} 条', color: ink, fontWeight: 'bold' },
      data: [
        { value: 46, name: '优先启动', itemStyle: { color: accent } },
        { value: 5, name: '第二批推广', itemStyle: { color: accent2 } },
        { value: 6, name: '中长期储备', itemStyle: { color: '#9aa8bf' } }
      ]
    }]
  });
  window.addEventListener('resize', function () { c2.resize(); });
})();
