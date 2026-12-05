FROM ros:humble-ros-base

RUN apt-get update \
    && apt-get install -y --no-install-recommends python3-pip \
    && rm -rf /var/lib/apt/lists/*

WORKDIR /app
COPY requirements.txt .
RUN pip3 install --no-cache-dir -r requirements.txt

COPY motion.py bridge.py ./

EXPOSE 8000
CMD ["bash", "-c", "source /opt/ros/humble/setup.bash && exec python3 bridge.py"]
