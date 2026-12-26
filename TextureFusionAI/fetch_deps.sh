#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p build/deps app/src/main/assets
MODEL=app/src/main/assets/realesr-general-x4v3.onnx
ORT=build/deps/onnxruntime-android-1.22.0.aar
if [[ ! -f "$MODEL" ]]; then curl -fL --retry 2 'https://huggingface.co/julienkay/Real-ESRGAN-onnx/resolve/main/onnx/realesr-general-x4v3.onnx' -o "$MODEL"; fi
if [[ ! -f "$ORT" ]]; then curl -fL --retry 2 'https://repo.maven.apache.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar' -o "$ORT"; fi
echo "2320f29a244ab02758a81283d627d9d86f4f7621da18f3ff51f48ceff4856a8a  $MODEL" | sha256sum -c -
echo "04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2  $ORT" | sha256sum -c -
[[ -f app/src/main/assets/LICENSE-Real-ESRGAN.txt ]] || curl -fL 'https://raw.githubusercontent.com/xinntao/Real-ESRGAN/master/LICENSE' -o app/src/main/assets/LICENSE-Real-ESRGAN.txt
[[ -f app/src/main/assets/LICENSE-ONNXRuntime.txt ]] || curl -fL 'https://raw.githubusercontent.com/microsoft/onnxruntime/v1.22.0/LICENSE' -o app/src/main/assets/LICENSE-ONNXRuntime.txt
[[ -f app/src/main/assets/NOTICE-ONNXRuntime.txt ]] || curl -fL 'https://raw.githubusercontent.com/microsoft/onnxruntime/v1.22.0/ThirdPartyNotices.txt' -o app/src/main/assets/NOTICE-ONNXRuntime.txt
unzip -qo "$ORT" -d build/deps/ort
