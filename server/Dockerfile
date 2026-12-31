FROM python:3.12-slim

WORKDIR /app

# 先拷贝依赖声明以充分利用镜像构建缓存
COPY pyproject.toml ./
COPY app ./app

RUN pip install --no-cache-dir .

EXPOSE 8000

CMD ["uvicorn", "app.main:app", "--host", "0.0.0.0", "--port", "8000"]
