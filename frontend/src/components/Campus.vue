<template>
  <svg viewBox="0 0 760 156" aria-hidden="true" class="campus-art">
    <defs>
      <linearGradient id="skyline" x2="0" y2="1">
        <stop stop-color="#a8c9ff" />
        <stop offset="1" stop-color="#d3e8ff" />
      </linearGradient>
      <linearGradient id="lawn" x2="0" y2="1">
        <stop stop-color="#99c1f8" />
        <stop offset="1" stop-color="#759eed" />
      </linearGradient>
      <pattern id="glass" width="8" height="7" patternUnits="userSpaceOnUse">
        <path fill="#6698ed" d="M0 0h5v5H0z" />
      </pattern>
      <pattern id="window" width="13" height="16" patternUnits="userSpaceOnUse">
        <path fill="#6c9add" d="M0 2h8v11H0z" />
        <path fill="#bee2ff" d="M2 3h1v9H2z" />
      </pattern>
      <g id="tower">
        <path d="M0 145V38l20-5V20l9-2V9h3v9l18 4v15l12 5v103" fill="#a5c7ff" />
        <path d="M29 18l21 4v14l12 6v100H29" fill="#7da5ed" />
        <path d="M5 41h27v96H5zM39 41h18v94H39z" fill="url(#glass)" />
        <path d="M-2 36l34-6 31 8v6l-31-7-34 5zM0 64h62v4H0zm0 36h62v4H0z" fill="#d5ebff" />
        <path d="M18 23h9v112h-9zM32 30h4v104h-4z" fill="#e6f4ff" />
        <path d="M41 26h6v5h-6z" fill="#4d83d5" />
      </g>
      <g id="tree">
        <path
          fill="currentColor"
          d="M0 0c-17 1-23-14-14-24-1-11 5-21 14-22 11 0 15 12 14 20 12 12 3 26-14 26"
        />
        <path d="M0 12v-43m0 20-9-9m9 1 7-8" fill="none" stroke="#487ec9" stroke-width="1.6" />
      </g>
      <g id="wing">
        <path fill="#e3f1ff" d="M0 0h130v46H0z" />
        <path fill="url(#window)" d="M1 7h129v33H1z" />
        <path fill="#6995df" d="M-6 1 6-9h121l11 10z" />
        <path stroke="#99bdef" stroke-width="4" d="M0 5h130M0 23h130M0 41h130" />
      </g>
    </defs>
    <circle cx="296" cy="64" r="32" fill="#fff6d7" />
    <g fill="white" opacity=".75">
      <path
        d="M75 80q7-12 27-12c8-23 38-24 50-4q22-4 25 12l57 4zM512 44q10-10 25-8c15-26 44-19 51-5q23-3 25 10l44 3zM220 26q8-6 15-5 12-17 26 0l35 5z"
      />
    </g>
    <g fill="none" stroke="#6397e7" stroke-width="2" stroke-linecap="round">
      <path d="M177 44q6-1 10 5 2-6 10-9m10 13q5-1 8 3 2-5 8-6M477 22q6-2 10 4 2-7 9-8" />
    </g>
    <path
      fill="url(#skyline)"
      opacity=".75"
      d="M20 147q50-37 134-34V97h28V81h16v32h10V93h44v27h45V90h26V66h21v50h141V91h32V68h20v52h67V95h43v19h23V64h17V52h33v60h40v44H0z"
    />
    <use href="#tower" x="356" />
    <use href="#tower" x="431" y="7" />
    <path d="M401 78h46v62h-46z" fill="#9bc1ff" />
    <path d="M403 83h42v51h-42z" fill="url(#glass)" />
    <g color="#91b9fb">
      <use
        v-for="n in 15"
        :key="n"
        href="#tree"
        :transform="'translate(' + (158 + n * 39) + ' 137) scale(' + (0.8 + (n % 4) * 0.16) + ')'"
      />
    </g>
    <use href="#wing" x="390" y="106" />
    <use href="#wing" x="590" y="106" />
    <g>
      <path fill="#a6c8fa" d="M498 145V89h22V76h64v13h25v56" />
      <path fill="#eff7ff" d="M519 80h66v66h-66z" />
      <path fill="#5385da" d="M488 91l12-11h104l13 11zm21-9 43-26 43 26z" />
      <path fill="#deeefe" d="M516 81l36-21 36 21z" />
      <circle cx="552" cy="72" r="6" fill="white" stroke="#6996e4" stroke-width="2" />
      <path d="M552 68v4l3 1" fill="none" stroke="#6996e4" />
      <path fill="#598ade" d="M527 94h51v48h-51z" />
      <path
        v-for="n in 6"
        :key="n"
        :d="'M' + (514 + n * 11) + ' 91v51'"
        stroke="#f0f7ff"
        stroke-width="5"
      />
      <path stroke="#7aa4e7" stroke-width="3" d="M515 90h75m-75 51h75m-79 5h83" />
    </g>
    <path fill="url(#lawn)" d="M4 156q277-41 543-4 94-27 214-9v14z" />
    <g
      v-for="(x, n) in [
        194, 220, 247, 278, 301, 327, 332, 360, 374, 415, 456, 485, 626, 671, 687, 706, 721, 745, 757,
      ]"
      :key="x"
      :color="['#86aff3', '#70a0ed', '#6094e7', '#5186df'][n % 4]"
    >
      <use
        href="#tree"
        :transform="
          'translate(' +
          x +
          ' ' +
          (138 + (n % 3) * 4) +
          ') scale(' +
          (n > 12 ? 1.3 + (n % 4) * 0.3 : 0.6 + (n % 4) * 0.22) +
          ')'
        "
      />
    </g>
    <path fill="#c1deff" d="M520 156l18-8h28l25 8z" />
  </svg>
</template>
