import {defineConfig} from 'vite';
export default defineConfig({server:{proxy:{'/api':'http://127.0.0.1:8080'}},build:{rollupOptions:{input:{owner:'index.html',mini:'mini.html',connected:'connected.html'}}}});
