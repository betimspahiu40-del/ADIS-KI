"""Official Unsloth Colab dependency recipe; no model download or credentials."""
import os
import subprocess
import sys

os.environ.update(WANDB_DISABLED="true", HF_HUB_DISABLE_IMPLICIT_TOKEN="1")
print("ADIS_INSTALL_START", flush=True)
subprocess.run([sys.executable, "-m", "pip", "install", "sentencepiece", "protobuf",
                "datasets==4.3.0", "huggingface_hub>=0.34.0", "hf_transfer"], check=True)
subprocess.run([sys.executable, "-m", "pip", "install", "--no-deps", "unsloth_zoo",
                "bitsandbytes", "accelerate", "peft", "trl", "triton", "unsloth"], check=True)
subprocess.run(["unsloth", "install-kernels"], check=True)
subprocess.run([sys.executable, "-m", "pip", "install", "--no-deps", "--upgrade", "torchao>=0.16.0"], check=True)
subprocess.run([sys.executable, "-m", "pip", "install", "transformers==4.57.6"], check=True)
subprocess.run([sys.executable, "-m", "pip", "install", "--no-deps", "trl==0.22.2"], check=True)
print("ADIS_INSTALL_COMPLETE", flush=True)
