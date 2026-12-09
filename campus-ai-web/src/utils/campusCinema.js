// Small, self-contained scene: real extruded geometry, lighting and a scroll-driven camera.
// No textures, third-party requests or permanent animation loop.
const multiply = (a,b) => {
  const out=new Float32Array(16)
  for(let c=0;c<4;c++) for(let r=0;r<4;r++) for(let i=0;i<4;i++) out[c*4+r]+=a[i*4+r]*b[c*4+i]
  return out
}
const normalize = v => {const n=Math.hypot(...v)||1;return v.map(x=>x/n)}
const cross=(a,b)=>[a[1]*b[2]-a[2]*b[1],a[2]*b[0]-a[0]*b[2],a[0]*b[1]-a[1]*b[0]]
function view(eye,target){
  const z=normalize(eye.map((x,i)=>x-target[i])),x=normalize(cross([0,1,0],z)),y=cross(z,x)
  return new Float32Array([x[0],y[0],z[0],0,x[1],y[1],z[1],0,x[2],y[2],z[2],0,-x.reduce((s,v,i)=>s+v*eye[i],0),-y.reduce((s,v,i)=>s+v*eye[i],0),-z.reduce((s,v,i)=>s+v*eye[i],0),1])
}
function projection(aspect){const f=1/Math.tan(35*Math.PI/360),near=.1,far=70;return new Float32Array([f/aspect,0,0,0,0,f,0,0,0,0,(far+near)/(near-far),-1,0,0,2*far*near/(near-far),0])}
function model(x,y,z,angle=0,tilt=0){
 const c=Math.cos(angle),s=Math.sin(angle),ct=Math.cos(tilt),st=Math.sin(tilt)
 return new Float32Array([c*ct,st,-s*ct,0,-c*st,ct,s*st,0,s,0,c,0,x,y,z,1])
}
function geometry(){
 const values=[]
 const triangle=(a,b,c,color)=>{const n=normalize(cross(b.map((v,i)=>v-a[i]),c.map((v,i)=>v-a[i])));for(const p of [a,b,c])values.push(...p,...n,...color)}
 const quad=(a,b,c,d,color)=>{triangle(a,b,c,color);triangle(a,c,d,color)}
 return {values,triangle,quad}
}
function extrudedMark() {
 const mesh = geometry()
 const polygons = [
  [[4,13],[21,3],[21,14],[14,18],[14,28],[4,34]],
  [[36,27],[19,37],[19,26],[26,22],[26,12],[36,6]],
 ]
 const planes = [[.28, .17, [.29, .40, .64]], [-.28, -.17, [.11, .16, .28]]]
 const capTriangles = [[0,2,1],[0,3,2],[0,5,3],[3,5,4]]
 const bevel = [.70, .76, .87]
 const sides = [.22, .26, .34]
 for (const polygon of polygons) {
  const points = polygon.map(([x,y]) => [(x-20)*.095,(20-y)*.095])
  const edge = (i, z) => [...points[i], z]
  const cap = (i, z) => [...points[i].map(axis => axis * .91), z]
  for (const [z, shoulder, material] of planes) {
   for (const ids of capTriangles) {
    const vertices = ids.map(i => cap(i, z))
    if (z < 0) vertices.reverse()
    mesh.triangle(...vertices, material)
   }
   for (let i = 0; i < points.length; i++) {
    const next = (i + 1) % points.length
    const face = [cap(next, z), cap(i, z), edge(i, shoulder), edge(next, shoulder)]
    if (z < 0) face.reverse()
    mesh.quad(...face, bevel)
   }
  }
  for (let i = 0; i < points.length; i++) {
   const next = (i + 1) % points.length
   mesh.quad(edge(next, .17), edge(i, .17), edge(i, -.17), edge(next, -.17), sides)
  }
 }
 return mesh.values
}
function box(w,h,d,color){
 const g=geometry(),x=w/2,z=d/2,y=h/2
 g.quad([-x,y,z],[x,y,z],[x,y,-z],[-x,y,-z],color)
 g.quad([-x,-y,z],[x,-y,z],[x,y,z],[-x,y,z],color)
 g.quad([x,-y,-z],[-x,-y,-z],[-x,y,-z],[x,y,-z],color)
 g.quad([x,-y,z],[x,-y,-z],[x,y,-z],[x,y,z],color)
 g.quad([-x,-y,-z],[-x,-y,z],[-x,y,z],[-x,y,-z],color)
 return g.values
}
function beveledPlinth(w, h, d, chamfer, face, edge) {
 const mesh = geometry()
 const corners = [[-w / 2, d / 2], [w / 2, d / 2], [w / 2, -d / 2], [-w / 2, -d / 2]]
 const bottom = corners.map(([x, z]) => [x, -h / 2, z])
 const shoulder = corners.map(([x, z]) => [x, h / 2 - chamfer, z])
 const top = corners.map(([x, z]) => [
  x - Math.sign(x) * chamfer, h / 2, z - Math.sign(z) * chamfer,
 ])
 mesh.quad(...top, face)
 for (const [index, point] of bottom.entries()) {
  const next = (index + 1) % corners.length
  mesh.quad(point, bottom[next], shoulder[next], shoulder[index], face)
  mesh.quad(shoulder[index], shoulder[next], top[next], top[index], edge)
 }
 return mesh.values
}
function ring(radius,width,color,start=0,end=Math.PI*2){
 const g=geometry()
 for(let i=0;i<160;i++){
  const a=start+(end-start)*i/160,b=start+(end-start)*(i+1)/160
  g.quad([Math.cos(a)*radius,0,Math.sin(a)*radius],[Math.cos(b)*radius,0,Math.sin(b)*radius],[Math.cos(b)*(radius+width),0,Math.sin(b)*(radius+width)],[Math.cos(a)*(radius+width),0,Math.sin(a)*(radius+width)],color)
 }
 return g.values
}
export function createCampusCinema(canvas){
 const gl=canvas.getContext('webgl',{alpha:true,antialias:true,powerPreference:'low-power',preserveDrawingBuffer:false})
 if(!gl)return null
 const vertex=`attribute vec3 position;attribute vec3 normal;attribute vec3 color;uniform mat4 world;uniform mat4 vp;varying vec3 vPosition;varying vec3 vNormal;varying vec3 vColor;void main(){vec4 p=world*vec4(position,1.);vPosition=p.xyz;vNormal=mat3(world)*normal;vColor=color;gl_Position=vp*p;}`
 const fragment=`
  precision mediump float;
  varying vec3 vPosition;
  varying vec3 vNormal;
  varying vec3 vColor;
  uniform vec3 eye;
  uniform float glow;
  uniform float pedestal;

  void main() {
    if (glow < 0.) {
      vec2 floorPosition = vPosition.xz;
      float floorFade = exp(-dot(floorPosition, floorPosition) * .12);
      vec2 shadowPosition = (floorPosition - vec2(.38, .25)) * vec2(.86, 1.08);
      float contact = exp(-dot(shadowPosition, shadowPosition));
      vec2 reflectedKey = (floorPosition - vec2(-1.4, -.7)) * vec2(.45, .53);
      vec2 reflectedRim = (floorPosition - vec2(2.15, .7)) * vec2(.67, .43);
      vec3 floor = vec3(.052, .073, .113)
        + vec3(.12, .19, .34) * exp(-dot(reflectedKey, reflectedKey))
        + vec3(.25, .135, .075) * exp(-dot(reflectedRim, reflectedRim));
      gl_FragColor = vec4(floor * (1. - contact * .86), floorFade * .78);
      return;
    }

    vec3 n = normalize(vNormal);
    if (!gl_FrontFacing) n = -n;
    vec3 v = normalize(eye - vPosition);
    vec3 coolKey = normalize(vec3(-3.3, 4.6, 4.8) - vPosition);
    vec3 warmRim = normalize(vec3(4.6, 3.2, -.6) - vPosition);
    float key = max(dot(n, coolKey), 0.);
    float fill = max(dot(n, warmRim), 0.);
    float edge = pow(1. - max(dot(n, v), 0.), 3.);
    float keySpecular = pow(max(dot(n, normalize(coolKey + v)), 0.), 23.);
    float rimSpecular = pow(max(dot(n, normalize(warmRim + v)), 0.), 48.);
    // Two softbox reflections in the satin face and polished bevel.
    vec3 reflected = reflect(-v, n);
    float band = (reflected.y - .08 - reflected.x * .50) * 3.6;
    float softbox = exp(-band * band) * smoothstep(-.70, .05, reflected.z);
    float faceBand = (vPosition.y - 2.35 + vPosition.x * .24) * 1.1;
    float satin = exp(-faceBand * faceBand) * smoothstep(.4, .7, n.z);
    float blueFill = smoothstep(-.25, .9, reflected.y);
    float reflectivity = mix(.25, 1., smoothstep(.32, .74, vColor.b));
    vec3 metal = vColor * (.42 + key * .66)
      + vec3(.69, .83, 1.) * (softbox * .38 + satin * .24 + keySpecular * .36) * reflectivity
      + vec3(.28, .45, .78) * (blueFill * .25 + edge * .24)
      + vec3(1., .65, .35) * (fill * .40 + rimSpecular * .42) * reflectivity;
    vec2 underMark = (vPosition.xz - vec2(.16, .02)) * vec2(.91, 2.15);
    float contact = pedestal * max(0., n.y) * exp(-dot(underMark, underMark));
    vec3 lit = mix(metal / (1. + .18 * metal) * (1. - .63 * contact), vColor, glow);
    float fog = smoothstep(7., 19., length(eye - vPosition));
    gl_FragColor = vec4(mix(lit, vec3(.038, .060, .105), fog), 1.);
  }`
 const shaders=[];const program=gl.createProgram()
 try{
  for(const [type,source] of [[gl.VERTEX_SHADER,vertex],[gl.FRAGMENT_SHADER,fragment]]){const shader=gl.createShader(type);shaders.push(shader);gl.shaderSource(shader,source);gl.compileShader(shader);if(!gl.getShaderParameter(shader,gl.COMPILE_STATUS))throw new Error('Scene shader unavailable');gl.attachShader(program,shader)}
  gl.linkProgram(program);if(!gl.getProgramParameter(program,gl.LINK_STATUS))throw new Error('Scene unavailable')
 }catch{shaders.forEach(s=>gl.deleteShader(s));gl.deleteProgram(program);return null}
 const attributes=['position','normal','color'].map(name=>gl.getAttribLocation(program,name)),uniforms=Object.fromEntries(['world','vp','eye','glow','pedestal'].map(name=>[name,gl.getUniformLocation(program,name)]))
 const meshes=[]
 function mesh(data){const buffer=gl.createBuffer();gl.bindBuffer(gl.ARRAY_BUFFER,buffer);gl.bufferData(gl.ARRAY_BUFFER,new Float32Array(data),gl.STATIC_DRAW);const result={buffer,count:data.length/9};meshes.push(result);return result}
 const mark = mesh(extrudedMark())
 const plinth = mesh(beveledPlinth(3.64, .22, 3.38, .072, [.16, .22, .34], [.38, .46, .61]))
 const rim = mesh(box(3.68, .035, 3.42, [.72, .47, .26]))
 const base = mesh(box(3.75, .11, 3.49, [.10, .14, .23]))
 const floor = mesh(box(50, .02, 50, [.035, .06, .075]))
 const orbit = mesh(ring(3.01, .010, [.18, .27, .43]))
 const accent = mesh(ring(3.01, .021, [.91, .66, .40], -.16, .54))
 let disposed=false
 function draw({progress=0,width,height,reduced=false,compact=false}={}){
  if(disposed||gl.isContextLost()||!width||!height)return
  const dpr=Math.min(window.devicePixelRatio||1,compact?1.25:1.65),w=Math.round(width*dpr),h=Math.round(height*dpr)
  if(canvas.width!==w||canvas.height!==h){canvas.width=w;canvas.height=h}
  gl.viewport(0,0,w,h);gl.clearColor(0,0,0,0);gl.clear(gl.COLOR_BUFFER_BIT|gl.DEPTH_BUFFER_BIT);gl.enable(gl.DEPTH_TEST);gl.enable(gl.BLEND);gl.blendFuncSeparate(gl.SRC_ALPHA,gl.ONE_MINUS_SRC_ALPHA,gl.ONE,gl.ONE_MINUS_SRC_ALPHA);gl.disable(gl.CULL_FACE);gl.useProgram(program)
  const p = reduced ? 0 : Math.min(1, Math.max(0, progress))
  const eye = compact ? [4.3 - p * .7, 3.15 + p * .65, 7.25 + p] : [5.6 - p * 1.8, 3.85 + p * .85, 8.55 + p * 1.15]
  const target = [0, compact ? 1.02 : 1.08, 0]
  gl.uniform3fv(uniforms.eye, eye)
  gl.uniformMatrix4fv(uniforms.vp, false, multiply(projection(width / height), view(eye, target)))
  function paint(m, world, glow = 0, pedestal = 0) {
   gl.bindBuffer(gl.ARRAY_BUFFER, m.buffer)
   attributes.forEach((location, index) => {
    gl.enableVertexAttribArray(location)
    gl.vertexAttribPointer(location, 3, gl.FLOAT, false, 36, index * 12)
   })
   gl.uniformMatrix4fv(uniforms.world, false, world)
   gl.uniform1f(uniforms.glow, glow)
   gl.uniform1f(uniforms.pedestal, pedestal)
   gl.drawArrays(gl.TRIANGLES, 0, m.count)
  }
  paint(floor, model(0, -.54, 0), -1)
  paint(orbit, model(0, -.51, 0), .8)
  paint(accent, model(0, -.5, 0, p * .44), .94)
  paint(base, model(0, -.45, 0, -.12))
  paint(rim, model(0, -.39, 0, -.12))
  paint(plinth, model(0, -.28, 0, -.12), 0, 1)
  paint(mark, model(0, 1.66, 0, -.40 + p * .56, -.07 + p * .05))
 }
 return {draw,dispose(){disposed=true;meshes.forEach(m=>gl.deleteBuffer(m.buffer));shaders.forEach(s=>gl.deleteShader(s));gl.deleteProgram(program)}}
}
