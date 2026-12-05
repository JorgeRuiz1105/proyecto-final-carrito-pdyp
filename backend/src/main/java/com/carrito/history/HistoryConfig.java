package com.carrito.history;

import com.carrito.config.CarritoProperties;
import com.mongodb.ConnectionString;
import com.mongodb.MongoClientSettings;
import com.mongodb.client.MongoClient;
import com.mongodb.client.MongoClients;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class HistoryConfig {

    private static final Logger log = LoggerFactory.getLogger(HistoryConfig.class);

    @Bean(destroyMethod = "")
    public HistoryDao historyDao(CarritoProperties properties) {
        CarritoProperties.Mongodb mongo = properties.mongodb();
        if (!mongo.enabled()) {
            log.info("MONGODB_URI vacío: historial en memoria");
            return new InMemoryHistoryDao();
        }
        MongoClientSettings settings = MongoClientSettings.builder()
                .applyConnectionString(new ConnectionString(mongo.uri().trim()))
                .applyToClusterSettings(cluster -> cluster.serverSelectionTimeout(6, TimeUnit.SECONDS))
                .applyToSocketSettings(socket -> socket.connectTimeout(6, TimeUnit.SECONDS))
                .build();
        MongoClient client = MongoClients.create(settings);
        String database = mongo.database() == null || mongo.database().isBlank() ? "carrito" : mongo.database();
        log.info("Historial en MongoDB Atlas, base de datos '{}'", database);
        return new MongoHistoryDao(client, database);
    }
}
