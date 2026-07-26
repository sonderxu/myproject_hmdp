const token = sessionStorage.getItem("token");

const util = {
  getUrlParam(name) {
    const reg = new RegExp("(^|&)" + name + "=([^&]*)(&|$)");
    const r = window.location.search.substr(1).match(reg);
    if (r != null) return decodeURI(r[2]);
    return null;
  },
  formatPrice(price) {
    return price / 100;
  }
};

axios.interceptors.request.use(function (config) {
  if (token) {
    config.headers.authorization = token;
  }
  return config;
}, function (error) {
  return Promise.reject(error);
});